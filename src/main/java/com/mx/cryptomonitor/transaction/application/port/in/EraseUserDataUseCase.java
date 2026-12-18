package com.mx.cryptomonitor.transaction.application.port.in;

import java.util.UUID;

/**
 * Borra las transacciones, el detalle de dividendos y las llaves de idempotencia de un usuario cuya
 * cuenta se elimina (ADR-0058 D4 paso 2). Es idempotente: borrar lo que ya no existe es éxito. Al
 * terminar publica {@code UserDataErasedEvent} en la misma transacción.
 */
public interface EraseUserDataUseCase {

  String MODULE = "transaction";

  void eraseUserData(UUID userId, UUID requestId);
}
