package com.mx.cryptomonitor.user.infrastructure.outbound.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import com.mx.cryptomonitor.shared.event.AuditEntry;
import com.mx.cryptomonitor.shared.event.AuditOutcome;
import com.mx.cryptomonitor.user.domain.repository.AuditLogRepository;

@ExtendWith(MockitoExtension.class)
class AuditLogPersistenceAdapterTest {

  private static final Instant OCCURRED_AT = Instant.parse("2026-11-19T23:45:00Z");

  @Mock private NamedParameterJdbcTemplate jdbcTemplate;
  @Mock private AuditLogRepository auditLogRepository;

  @InjectMocks private AuditLogPersistenceAdapter adapter;

  @Test
  void persistIssuesASingleIdempotentInsertWithTheEventTime() {
    UUID eventId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();

    adapter.persist(entry(eventId, userId));

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbcTemplate).update(sql.capture(), params.capture());
    assertThat(sql.getValue()).contains("WHERE NOT EXISTS").contains("FROM users u");
    MapSqlParameterSource values = (MapSqlParameterSource) params.getValue();
    assertThat(values.getValue("logId")).isEqualTo(eventId);
    assertThat(values.getValue("actorId")).isEqualTo(userId);
    assertThat(values.getValue("eventType")).isEqualTo("AUTH_LOGIN_SUCCESS");
    assertThat(values.getValue("ipAddress")).isEqualTo("203.0.113.5");
    assertThat(values.getValue("userAgent")).isEqualTo("JUnit");
    assertThat(values.getValue("occurredAt")).isEqualTo(OCCURRED_AT.atOffset(ZoneOffset.UTC));
    assertThat(values.getValue("occurredAt")).isInstanceOf(OffsetDateTime.class);
  }

  @Test
  void persistPropagatesFailuresSoTheOutboxCanRetry() {
    doThrow(new DataAccessResourceFailureException("db down"))
        .when(jdbcTemplate)
        .update(anyString(), any(SqlParameterSource.class));

    assertThatThrownBy(() -> adapter.persist(entry(UUID.randomUUID(), null)))
        .isInstanceOf(DataAccessResourceFailureException.class);
  }

  @Test
  void persistNeverUsesTheJpaRepository() {
    adapter.persist(entry(UUID.randomUUID(), null));

    verifyNoInteractions(auditLogRepository);
  }

  @Test
  void detachDelegatesToRepository() {
    UUID userId = UUID.randomUUID();

    adapter.detachUserFromAuditLogs(userId);

    verify(auditLogRepository).detachUserFromLogs(eq(userId));
  }

  private static AuditEntry entry(UUID eventId, UUID userId) {
    return new AuditEntry(
        1,
        eventId,
        OCCURRED_AT,
        userId,
        "AUTH_LOGIN_SUCCESS",
        AuditOutcome.SUCCESS,
        "Authentication succeeded",
        "203.0.113.5",
        "JUnit",
        "trace-1",
        "req-1");
  }
}
