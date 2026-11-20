package com.mx.cryptomonitor.user.application.port.out;

import java.util.UUID;

import com.mx.cryptomonitor.shared.event.AuditEntry;

public interface AuditLogPersistencePort {

  /**
   * Inserta la entrada una sola vez: si ya existe una fila con su {@code eventId} (reenvío tras una
   * caída), no hace nada. Las excepciones se propagan para que el outbox sepa que debe reintentar.
   */
  void persist(AuditEntry entry);

  void detachUserFromAuditLogs(UUID userId);
}
