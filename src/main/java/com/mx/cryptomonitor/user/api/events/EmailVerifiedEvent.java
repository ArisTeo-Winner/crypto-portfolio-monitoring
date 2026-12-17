package com.mx.cryptomonitor.user.api.events;

import java.time.Instant;
import java.util.UUID;

import com.mx.cryptomonitor.shared.event.DomainEvent;

/**
 * La cuenta confirmó su correo (ADR-0057 D2.1b). Dispara la bienvenida; no lleva el correo ni el
 * código usado.
 */
public record EmailVerifiedEvent(
    UUID eventId, int schemaVersion, Instant occurredAt, UUID userId, String locale)
    implements DomainEvent {

  public static final int SCHEMA_VERSION = 1;

  public static EmailVerifiedEvent of(UUID userId, String locale) {
    return new EmailVerifiedEvent(
        UUID.randomUUID(), SCHEMA_VERSION, Instant.now(), userId, locale);
  }
}
