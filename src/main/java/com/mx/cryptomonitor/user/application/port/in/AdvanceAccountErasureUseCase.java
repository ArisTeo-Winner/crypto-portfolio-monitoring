package com.mx.cryptomonitor.user.application.port.in;

import java.util.List;
import java.util.UUID;

/**
 * Lo que el job programado hace con la saga de borrado (ADR-0058 D4 pasos 1 y 5). Cada solicitud
 * avanza en su propia transacción: un fallo no detiene a las demás.
 */
public interface AdvanceAccountErasureUseCase {

  /** Solicitudes cuya gracia ya venció. */
  List<UUID> findDueRequests();

  /** Arranca el borrado: la cuenta pasa a {@code ERASING} y se pide su turno al primer módulo. */
  void startErasure(UUID requestId);

  /** Borrados cuyo módulo en turno no confirmó a tiempo. */
  List<UUID> findStalledRequests();

  /** Vuelve a pedir el turno al módulo atorado o, si agotó los reintentos, alerta una vez. */
  void retryStalled(UUID requestId);
}
