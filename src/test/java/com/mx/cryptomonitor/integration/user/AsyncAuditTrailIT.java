package com.mx.cryptomonitor.integration.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.mx.cryptomonitor.integration.support.InfraIntegrationTest;
import com.mx.cryptomonitor.shared.event.AuditEntry;
import com.mx.cryptomonitor.user.application.port.out.AuditLogPersistencePort;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;

/**
 * ADR-0039 F1 contra PostgreSQL real: la auditoría se escribe después del commit, nunca registra
 * éxitos de operaciones revertidas, sobrevive a un fallo de escritura y no pide conexiones extra.
 */
@SpringBootTest
@ActiveProfiles("test")
class AsyncAuditTrailIT extends InfraIntegrationTest {

  private static final Duration WAIT = Duration.ofSeconds(10);

  @Autowired private AuditLogService auditLogService;
  @Autowired private TransactionTemplate transactionTemplate;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private IncompleteEventPublications incompleteEventPublications;

  @MockitoSpyBean private AuditLogPersistencePort auditLogPersistencePort;

  @Test
  void durableSuccessIsWrittenAfterCommitAndItsPublicationIsCleared() {
    String description = uniqueDescription("commit");

    transactionTemplate.executeWithoutResult(
        status ->
            auditLogService.log(AuditEventType.TRANSACTION_CREATE_SUCCESS, description, null));

    await().atMost(WAIT).until(() -> auditRows(description) == 1);
    await().atMost(WAIT).until(() -> pendingPublications(description) == 0);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT event_type FROM audit_logs WHERE description = ?",
                String.class,
                description))
        .isEqualTo("TRANSACTION_CREATE_SUCCESS");
  }

  @Test
  void durableSuccessOfARolledBackOperationIsNeverWritten() {
    String description = uniqueDescription("rollback");

    transactionTemplate.executeWithoutResult(
        status -> {
          auditLogService.log(AuditEventType.TRANSACTION_CREATE_SUCCESS, description, null);
          status.setRollbackOnly();
        });

    await()
        .during(Duration.ofSeconds(1))
        .atMost(Duration.ofSeconds(3))
        .until(() -> auditRows(description) == 0);
    assertThat(pendingPublications(description)).isZero();
  }

  @Test
  void bestEffortFailureIsWrittenEvenWhenTheOperationRollsBack() {
    String description = uniqueDescription("failure");

    transactionTemplate.executeWithoutResult(
        status -> {
          auditLogService.log(AuditEventType.TRANSACTION_CREATE_FAILED, description, null);
          status.setRollbackOnly();
        });

    await().atMost(WAIT).until(() -> auditRows(description) == 1);
  }

  @Test
  void eventsPublishedWithoutATransactionAreWritten() {
    String failure = uniqueDescription("no-tx-failure");
    String success = uniqueDescription("no-tx-success");

    auditLogService.log(AuditEventType.AUTH_LOGIN_FAILED, failure, null);
    auditLogService.log(AuditEventType.AUTH_LOGOUT_SUCCESS, success, null);

    await().atMost(WAIT).until(() -> auditRows(failure) == 1 && auditRows(success) == 1);
    await().atMost(WAIT).until(() -> pendingPublications(success) == 0);
  }

  @Test
  void unknownActorIsStoredWithoutUserReference() {
    String description = uniqueDescription("unknown-actor");

    auditLogService.log(AuditEventType.AUTH_LOGIN_FAILED, description, UUID.randomUUID());

    await().atMost(WAIT).until(() -> auditRows(description) == 1);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE description = ? AND user_id IS NULL",
                Integer.class,
                description))
        .isEqualTo(1);
  }

  @Test
  void failedDurableWriteStaysInTheOutboxAndIsWrittenOnceWhenResubmitted() {
    String description = uniqueDescription("resubmit");
    doThrow(new DataAccessResourceFailureException("db down"))
        .doCallRealMethod()
        .when(auditLogPersistencePort)
        .persist(any(AuditEntry.class));

    transactionTemplate.executeWithoutResult(
        status ->
            auditLogService.log(AuditEventType.TRANSACTION_DELETE_SUCCESS, description, null));

    await().atMost(WAIT).until(() -> pendingPublications(description) == 1);
    assertThat(auditRows(description)).isZero();

    incompleteEventPublications.resubmitIncompletePublications(publication -> true);

    await().atMost(WAIT).until(() -> auditRows(description) == 1);
    await().atMost(WAIT).until(() -> pendingPublications(description) == 0);
    doCallRealMethod().when(auditLogPersistencePort).persist(any(AuditEntry.class));
  }

  /**
   * Regresión de H2 (ADR-0039): con REQUIRES_NEW cada operación retenía su conexión y pedía otra;
   * con más hilos que conexiones (pool de 5 en tests) todos esperaban el connection-timeout de 20
   * s.
   */
  @Test
  void concurrentTransactionsBeyondPoolSizeDoNotWaitForASecondConnection() throws Exception {
    String prefix = uniqueDescription("concurrency");
    int operations = 12;
    ExecutorService pool = Executors.newFixedThreadPool(operations);
    try {
      List<Future<?>> futures = new ArrayList<>();
      long start = System.nanoTime();
      for (int i = 0; i < operations; i++) {
        String description = prefix + "-" + i;
        futures.add(
            pool.submit(
                () ->
                    transactionTemplate.executeWithoutResult(
                        status -> {
                          jdbcTemplate.execute("SELECT pg_sleep(0.2)");
                          auditLogService.log(
                              AuditEventType.TRANSACTION_CREATE_SUCCESS, description, null);
                        })));
      }
      for (Future<?> future : futures) {
        future.get(15, TimeUnit.SECONDS);
      }
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    } finally {
      pool.shutdownNow();
    }

    await()
        .atMost(WAIT)
        .until(
            () ->
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE description LIKE ?",
                        Integer.class,
                        prefix + "-%")
                    == operations);
  }

  private int auditRows(String description) {
    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM audit_logs WHERE description = ?", Integer.class, description);
  }

  private int pendingPublications(String description) {
    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM event_publication"
            + " WHERE completion_date IS NULL AND serialized_event LIKE ?",
        Integer.class,
        "%" + description + "%");
  }

  private static String uniqueDescription(String scenario) {
    return "adr0039-" + scenario + "-" + UUID.randomUUID();
  }
}
