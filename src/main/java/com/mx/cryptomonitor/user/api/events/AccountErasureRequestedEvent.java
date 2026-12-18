package com.mx.cryptomonitor.user.api.events;

import java.time.Instant;
import java.util.UUID;

import com.mx.cryptomonitor.shared.event.DomainEvent;

/**
 * Venció la gracia y es el turno de {@code module} de borrar los datos del usuario (ADR-0058 D4).
 * Solo actúa el módulo nombrado; los demás lo ignoran. Se publica de nuevo si el módulo no confirma
 * a tiempo, así que borrar debe ser idempotente. Sin PII: solo identificadores.
 */
public record AccountErasureRequestedEvent(
    UUID eventId, int schemaVersion, Instant occurredAt, UUID userId, UUID requestId, String module)
    implements DomainEvent {

  public static final int SCHEMA_VERSION = 1;

  public static AccountErasureRequestedEvent of(
      UUID userId, UUID requestId, String module, Instant occurredAt) {
    return new AccountErasureRequestedEvent(
        UUID.randomUUID(), SCHEMA_VERSION, occurredAt, userId, requestId, module);
  }
}
