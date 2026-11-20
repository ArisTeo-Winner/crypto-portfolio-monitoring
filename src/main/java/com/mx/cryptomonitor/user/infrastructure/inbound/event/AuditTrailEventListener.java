package com.mx.cryptomonitor.user.infrastructure.inbound.event;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.mx.cryptomonitor.shared.event.AuditTrailEvent;
import com.mx.cryptomonitor.user.application.port.in.RecordAuditEntryUseCase;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * ADR-0039: escribe la bitácora fuera del hilo de la petición.
 *
 * <p>{@code fallbackExecution = true}: los eventos publicados sin transacción activa (p. ej. un
 * login fallido) también se procesan, de inmediato y en el executor.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AuditTrailEventListener {

  static final String PERSISTED = "audit.events.persisted";
  static final String FAILED = "audit.events.failed";

  private final RecordAuditEntryUseCase recordAuditEntry;
  private final MeterRegistry meterRegistry;

  /**
   * Solo corre si el negocio confirmó. La publicación ya está en el outbox: si esto lanza, queda
   * incompleta y Modulith la reenvía al arrancar. Por eso aquí no se traga la excepción. La
   * escritura y el marcado de "completada" comparten esta transacción.
   */
  @Async("auditExecutor")
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void onDurable(AuditTrailEvent.Durable event) {
    try {
      recordAuditEntry.record(event.entry());
      meterRegistry.counter(PERSISTED, "tier", "durable").increment();
    } catch (RuntimeException ex) {
      meterRegistry.counter(FAILED, "tier", "durable").increment();
      log.error(
          "Audit write failed; outbox will resubmit eventId={} eventType={}",
          event.entry().eventId(),
          event.entry().eventType(),
          ex);
      throw ex;
    }
  }

  /**
   * AFTER_COMPLETION y no AFTER_COMMIT: un fallo suele terminar en rollback y aun así debe quedar
   * registrado. Esta fase no pasa por el outbox, así que un error aquí solo se cuenta y se loggea.
   */
  @Async("auditExecutor")
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
  public void onBestEffort(AuditTrailEvent.BestEffort event) {
    try {
      recordAuditEntry.record(event.entry());
      meterRegistry.counter(PERSISTED, "tier", "best-effort").increment();
    } catch (RuntimeException ex) {
      meterRegistry.counter(FAILED, "tier", "best-effort").increment();
      log.error(
          "Audit write failed and was dropped eventId={} eventType={}",
          event.entry().eventId(),
          event.entry().eventType(),
          ex);
    }
  }
}
