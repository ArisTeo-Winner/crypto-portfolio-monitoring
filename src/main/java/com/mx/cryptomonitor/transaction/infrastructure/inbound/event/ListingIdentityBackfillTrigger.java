package com.mx.cryptomonitor.transaction.infrastructure.inbound.event;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.transaction.application.port.in.ListingIdentityStampingUseCase;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Respaldo de identidad de listados (ADR-0040 F2): al arrancar y cada día vuelve a pedir los
 * listados de las operaciones que siguen sin FIGI. Cubre las filas anteriores a F2 y los pedidos
 * que se perdieron (cola llena, reinicio). Pedir es barato: {@code asset} no consulta a ningún
 * proveedor por un listado ya resuelto, ni antes de su próximo reintento.
 */
@Component
@ConditionalOnProperty(
    name = "listing-identity.enabled",
    havingValue = "true",
    matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class ListingIdentityBackfillTrigger {

  private final ListingIdentityStampingUseCase listingIdentity;

  @Value("${listing-identity.backfill-on-startup:true}")
  private boolean backfillOnStartup;

  @EventListener(ApplicationReadyEvent.class)
  public void onStartup() {
    if (backfillOnStartup) {
      run();
    }
  }

  @Scheduled(cron = "${listing-identity.backfill-cron:0 0 7 * * *}")
  public void daily() {
    run();
  }

  private void run() {
    try {
      int requested = listingIdentity.requestMissing();
      if (requested > 0) {
        log.info("Identidad de listados: {} listados sin FIGI pedidos de nuevo", requested);
      }
    } catch (RuntimeException ex) {
      log.warn("Fallo el respaldo de identidad de listados: {}", ex.getClass().getSimpleName());
    }
  }
}
