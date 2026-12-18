package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.UUID;

/**
 * Borra los portafolios, las posiciones y el historial en caché de un usuario cuya cuenta se
 * elimina (ADR-0058 D4 paso 2). Es idempotente: borrar lo que ya no existe es éxito. Al terminar
 * publica {@code UserDataErasedEvent} en la misma transacción.
 */
public interface EraseUserDataUseCase {

  String MODULE = "portfolio";

  void eraseUserData(UUID userId, UUID requestId);
}
