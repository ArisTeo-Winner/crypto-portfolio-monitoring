package com.mx.cryptomonitor.statementimport.application.port.in;

import java.util.UUID;

/**
 * Borra los trabajos de importación y los archivos subidos de un usuario cuya cuenta se elimina
 * (ADR-0058 D4 paso 2). Es idempotente: borrar lo que ya no existe es éxito. Al terminar publica
 * {@code UserDataErasedEvent} en la misma transacción.
 */
public interface EraseUserDataUseCase {

  String MODULE = "statementimport";

  void eraseUserData(UUID userId, UUID requestId);
}
