package com.mx.cryptomonitor.shared.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Un módulo terminó de borrar los datos de un usuario (ADR-0058 D4 paso 3). Lo publican todos los
 * módulos dueños de datos y lo consume {@code user}; vive en {@code shared} para no crear ciclos.
 */
public record UserDataErasedEvent(
    UUID eventId, int schemaVersion, Instant occurredAt, UUID userId, UUID requestId, String module)
    implements DomainEvent {

  public static final int SCHEMA_VERSION = 1;

  public static UserDataErasedEvent of(
      UUID userId, UUID requestId, String module, Instant occurredAt) {
    return new UserDataErasedEvent(
        UUID.randomUUID(), SCHEMA_VERSION, occurredAt, userId, requestId, module);
  }
}
