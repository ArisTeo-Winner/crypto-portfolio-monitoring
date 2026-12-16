package com.mx.cryptomonitor.user.api.events;

import java.time.Instant;
import java.util.UUID;

import com.mx.cryptomonitor.shared.event.DomainEvent;

/**
 * Se pidió restablecer la contraseña de una cuenta existente (ADR-0057 D2.2). No lleva el token ni
 * el enlace: esos solo viajan en el correo.
 */
public record PasswordResetRequestedEvent(
    UUID eventId,
    int schemaVersion,
    Instant occurredAt,
    UUID userId,
    String locale,
    Outcome outcome,
    String clientIpMasked)
    implements DomainEvent {

  public static final int SCHEMA_VERSION = 1;

  public enum Outcome {
    LINK_SENT,
    LIMIT_REACHED
  }

  public static PasswordResetRequestedEvent of(
      UUID userId, String locale, Outcome outcome, String clientIpMasked) {
    return new PasswordResetRequestedEvent(
        UUID.randomUUID(), SCHEMA_VERSION, Instant.now(), userId, locale, outcome, clientIpMasked);
  }
}
