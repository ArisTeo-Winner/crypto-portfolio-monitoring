package com.mx.cryptomonitor.marketdata.application.port.out;

import java.util.UUID;

/**
 * Auditoría de la administración del calendario (ADR-0043 D5). Las acciones exitosas viajan por el
 * outbox (sin pérdida, solo si el negocio confirmó); los rechazos son best-effort.
 */
public interface CalendarAuditPort {

  void record(Action action, UUID actorId, String description);

  enum Action {
    DRAFT_CREATED,
    DRAFT_UPDATED,
    DRAFT_DISCARDED,
    PUBLISHED,
    WITHDRAWN,
    OVERRIDE_CREATED,
    OVERRIDE_REVOKED,
    ACTION_FAILED
  }
}
