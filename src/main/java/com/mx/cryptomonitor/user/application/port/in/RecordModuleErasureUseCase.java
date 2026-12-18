package com.mx.cryptomonitor.user.application.port.in;

import java.util.UUID;

/**
 * Un módulo confirmó que borró los datos del usuario (ADR-0058 D4 paso 3). Idempotente: una
 * confirmación repetida o tardía no avanza la saga dos veces.
 */
public interface RecordModuleErasureUseCase {

  void recordModuleErased(UUID requestId, UUID userId, String module);
}
