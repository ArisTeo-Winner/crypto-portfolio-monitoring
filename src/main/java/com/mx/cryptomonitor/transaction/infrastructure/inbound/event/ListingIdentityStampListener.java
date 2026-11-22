package com.mx.cryptomonitor.transaction.infrastructure.inbound.event;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.mx.cryptomonitor.shared.event.ListingIdentityResolvedEvent;
import com.mx.cryptomonitor.transaction.application.port.in.ListingIdentityStampingUseCase;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Sella las operaciones de un listado cuando {@code asset} lo anuncia resuelto (ADR-0040 F2). El
 * anuncio sale del executor de identidad o de un proceso programado, nunca del hilo de una
 * petición, así que se atiende en ese mismo hilo. Un fallo solo se registra: el respaldo diario lo
 * vuelve a intentar.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ListingIdentityStampListener {

  private final ListingIdentityStampingUseCase listingIdentity;

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onResolved(ListingIdentityResolvedEvent event) {
    try {
      listingIdentity.stamp(event);
    } catch (RuntimeException ex) {
      log.warn(
          "No se pudo sellar la identidad del listado {}/{}: {}",
          event.symbol(),
          event.compositeCode(),
          ex.getClass().getSimpleName());
    }
  }
}
