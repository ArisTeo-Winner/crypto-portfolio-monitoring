package com.mx.cryptomonitor.ratebook.application.port.out;

import java.util.UUID;

/**
 * Auditoría de la administración del tarifario (ADR-0047 D5). Las acciones exitosas viajan por el
 * outbox, en la transacción del cambio; los rechazos son best-effort.
 */
public interface RatebookAuditPort {

  void record(Action action, UUID actorId, String description);

  enum Action {
    DRAFT_CREATED,
    DRAFT_UPDATED,
    DRAFT_DISCARDED,
    PUBLISHED,
    WITHDRAWN,
    ACTION_FAILED
  }
}
