package com.mx.cryptomonitor.user.api.events;

import java.time.Instant;
import java.util.UUID;

import com.mx.cryptomonitor.shared.event.DomainEvent;

/** Cambió la contraseña de una cuenta, por enlace de reset o desde el perfil (ADR-0057 D2.3). */
public record PasswordChangedEvent(
    UUID eventId,
    int schemaVersion,
    Instant occurredAt,
    UUID userId,
    String locale,
    ChangeMethod changeMethod,
    int sessionsRevoked,
    String clientIpMasked,
    String userAgentSummary)
    implements DomainEvent {

  public static final int SCHEMA_VERSION = 1;

  public enum ChangeMethod {
    RESET_LINK,
    PROFILE
  }

  public static PasswordChangedEvent of(
      UUID userId,
      String locale,
      ChangeMethod method,
      int sessionsRevoked,
      String clientIpMasked,
      String userAgentSummary) {
    return new PasswordChangedEvent(
        UUID.randomUUID(),
        SCHEMA_VERSION,
        Instant.now(),
        userId,
        locale,
        method,
        sessionsRevoked,
        clientIpMasked,
        userAgentSummary);
  }
}
