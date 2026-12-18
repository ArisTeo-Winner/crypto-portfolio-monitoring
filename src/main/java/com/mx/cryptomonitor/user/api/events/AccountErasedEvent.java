package com.mx.cryptomonitor.user.api.events;

import java.time.Instant;
import java.util.UUID;

import com.mx.cryptomonitor.shared.event.DomainEvent;

/** Todos los módulos borraron y la cuenta quedó como lápida anónima (ADR-0058 D4 paso 4). */
public record AccountErasedEvent(
    UUID eventId, int schemaVersion, Instant occurredAt, UUID userId, UUID requestId)
    implements DomainEvent {

  public static final int SCHEMA_VERSION = 1;

  public static AccountErasedEvent of(UUID userId, UUID requestId, Instant occurredAt) {
    return new AccountErasedEvent(UUID.randomUUID(), SCHEMA_VERSION, occurredAt, userId, requestId);
  }
}
