package com.mx.cryptomonitor.shared.infrastructure.event;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Reenvío de eventos pendientes del outbox (ADR-0047 D0, Regla 3; ADR-0039). Modulith reenvía lo
 * pendiente al arrancar; este job cubre lo que falle con la aplicación arriba: cada minuto vuelve a
 * entregar lo que lleve más de {@code outbox.resubmit.older-than} sin completarse.
 *
 * <p>Expone {@code outbox.publications.incomplete} (pendientes viejos) para alertar si algo se
 * acumula. Un listener que falla siempre vuelve a fallar en cada reenvío: la métrica lo hace
 * visible.
 */
@Slf4j
@Component
@ConditionalOnProperty(
    name = "outbox.resubmit.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class OutboxResubmissionJob {

  private final IncompleteEventPublications incomplete;
  private final JdbcTemplate jdbc;
  private final Clock clock;
  private final Duration olderThan;
  private final AtomicLong lastIncomplete = new AtomicLong();

  public OutboxResubmissionJob(
      IncompleteEventPublications incomplete,
      JdbcTemplate jdbc,
      Clock clock,
      MeterRegistry meters,
      @Value("${outbox.resubmit.older-than:PT5M}") Duration olderThan) {
    this.incomplete = incomplete;
    this.jdbc = jdbc;
    this.clock = clock;
    this.olderThan = olderThan;
    Gauge.builder("outbox.publications.incomplete", lastIncomplete, AtomicLong::get)
        .description("Publicaciones del outbox sin completar más viejas que el umbral de reenvío")
        .register(meters);
  }

  @Scheduled(fixedDelayString = "${outbox.resubmit.fixed-delay:PT1M}")
  public void resubmit() {
    try {
      long pending = countOlderThanThreshold();
      lastIncomplete.set(pending);
      if (pending > 0) {
        log.warn("Reenviando {} publicaciones pendientes del outbox", pending);
        incomplete.resubmitIncompletePublicationsOlderThan(olderThan);
      }
    } catch (RuntimeException ex) {
      // El job no debe tumbar el programador; el siguiente ciclo lo vuelve a intentar.
      log.warn("No se pudo revisar el outbox: {}", ex.getClass().getSimpleName());
    }
  }

  long countOlderThanThreshold() {
    Long count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM event_publication WHERE completion_date IS NULL"
                + " AND publication_date < ?",
            Long.class,
            Timestamp.from(clock.instant().minus(olderThan)));
    return count == null ? 0 : count;
  }
}
