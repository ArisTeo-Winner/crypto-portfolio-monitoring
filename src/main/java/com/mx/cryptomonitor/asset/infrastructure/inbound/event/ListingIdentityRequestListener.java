package com.mx.cryptomonitor.asset.infrastructure.inbound.event;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.mx.cryptomonitor.asset.application.service.ListingIdentityService;
import com.mx.cryptomonitor.shared.event.ListingIdentityRequestedEvent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Resuelve el listado de una operación después de que se confirma, en el executor de identidad
 * (ADR-0040 F2). Un fallo no afecta la operación: el listado queda pendiente y lo retoman el
 * reintento programado o el respaldo diario de {@code transaction}.
 *
 * <p>{@code fallbackExecution = true}: el respaldo publica sin transacción activa.
 */
@Component
@ConditionalOnProperty(
    name = "listing-identity.enabled",
    havingValue = "true",
    matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class ListingIdentityRequestListener {

  private final ListingIdentityService listingIdentityService;

  @Async("listingIdentityExecutor")
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onRequested(ListingIdentityRequestedEvent event) {
    try {
      listingIdentityService.request(
          event.symbol(), event.assetType(), event.exchange(), event.currency());
    } catch (RuntimeException ex) {
      log.warn(
          "No se pudo identificar el listado de {}: {}",
          event.symbol(),
          ex.getClass().getSimpleName());
    }
  }

  @Scheduled(cron = "${listing-identity.retry-cron:0 45 6 * * *}")
  public void retryDue() {
    try {
      listingIdentityService.retryDue();
    } catch (RuntimeException ex) {
      log.warn("Fallo el reintento de identidad de listados: {}", ex.getClass().getSimpleName());
    }
  }
}
