package com.mx.cryptomonitor.transaction.infrastructure.inbound.event;

import java.util.Set;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.transaction.application.port.in.PositionCurrencyRepairUseCase;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Al arrancar corrige las posiciones con la moneda equivocada. Sin ninguna, solo cuesta una
 * consulta. Corre en el hilo único de identidad de listados: no retrasa el arranque ni compite con
 * el sellado, que escribe las mismas filas.
 */
@Component
@ConditionalOnProperty(
    name = "portfolio.position-currency-repair.enabled",
    havingValue = "true",
    matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class PositionCurrencyRepairTrigger {

  private final PositionCurrencyRepairUseCase positionCurrencyRepair;

  @Async("listingIdentityExecutor")
  @EventListener(ApplicationReadyEvent.class)
  public void onStartup() {
    Set<UUID> users = positionCurrencyRepair.usersWithMislabeledPositions();
    int repaired = 0;
    for (UUID userId : users) {
      try {
        positionCurrencyRepair.repair(userId);
        repaired++;
      } catch (RuntimeException ex) {
        log.warn(
            "No se pudo corregir la moneda de las posiciones de un usuario; se reintenta en el"
                + " próximo arranque: {}",
            ex.getClass().getSimpleName());
      }
    }
    if (!users.isEmpty()) {
      log.info(
          "Moneda de posiciones (ADR-0032 D2): {} de {} portafolios corregidos",
          repaired,
          users.size());
    }
  }
}
