package com.mx.cryptomonitor.transaction.application.port.in;

import java.util.Set;
import java.util.UUID;

/** Corrige las posiciones guardadas en una moneda distinta de la de sus operaciones. */
public interface PositionCurrencyRepairUseCase {

  Set<UUID> usersWithMislabeledPositions();

  void repair(UUID userId);
}
