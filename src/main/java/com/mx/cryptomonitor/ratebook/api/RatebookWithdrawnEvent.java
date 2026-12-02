package com.mx.cryptomonitor.ratebook.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Hecho: se retiró la versión vigente de un ámbito sin reemplazo (ADR-0047 D0, Regla 3). Desde ese
 * momento el ámbito no tiene tasas publicadas.
 */
public record RatebookWithdrawnEvent(
    UUID eventId,
    Instant occurredAt,
    int schemaVersion,
    UUID publicationId,
    RatebookKind kind,
    String scope,
    int version) {

  public static final int CURRENT_SCHEMA_VERSION = 1;

  public String orderingKey() {
    return kind.name() + ":" + scope;
  }
}
