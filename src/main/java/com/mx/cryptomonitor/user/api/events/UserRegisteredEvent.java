package com.mx.cryptomonitor.user.api.events;

import java.time.Instant;
import java.util.UUID;

import com.mx.cryptomonitor.shared.event.DomainEvent;

/**
 * Se registró una cuenta (ADR-0057 D2.1). No lleva el código de verificación: lo genera y lo envía
 * quien escucha, para que nunca quede en el outbox.
 */
public record UserRegisteredEvent(
    UUID eventId,
    int schemaVersion,
    Instant occurredAt,
    UUID userId,
    String locale,
    RegistrationMethod registrationMethod,
    boolean emailVerificationRequired)
    implements DomainEvent {

  public static final int SCHEMA_VERSION = 1;

  public enum RegistrationMethod {
    LOCAL,
    GOOGLE
  }

  public static UserRegisteredEvent of(
      UUID userId, String locale, RegistrationMethod method, boolean verificationRequired) {
    return new UserRegisteredEvent(
        UUID.randomUUID(),
        SCHEMA_VERSION,
        Instant.now(),
        userId,
        locale,
        method,
        verificationRequired);
  }
}
