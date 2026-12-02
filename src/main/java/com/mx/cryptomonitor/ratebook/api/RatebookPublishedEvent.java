package com.mx.cryptomonitor.ratebook.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Hecho: se publicó una versión del tarifario (ADR-0047 D0, Regla 3). Viaja por el outbox de
 * Modulith; su forma solo cambia de manera aditiva y una ruptura es un tipo nuevo.
 *
 * <p>Llave de orden para un broker externo: {@code kind:scope}.
 *
 * @param supersededId versión que deja de estar vigente; null si es la primera
 */
public record RatebookPublishedEvent(
    UUID eventId,
    Instant occurredAt,
    int schemaVersion,
    UUID publicationId,
    RatebookKind kind,
    String scope,
    int version,
    UUID supersededId) {

  public static final int CURRENT_SCHEMA_VERSION = 1;

  /** Llave de orden: todas las versiones de un mismo ámbito, en orden. */
  public String orderingKey() {
    return kind.name() + ":" + scope;
  }
}
