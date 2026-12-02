package com.mx.cryptomonitor.portfolio.infrastructure.inbound.event;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.mx.cryptomonitor.portfolio.application.port.in.PrewarmPriceHistoryUseCase;
import com.mx.cryptomonitor.shared.event.TransactionRegisteredEvent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * ADR-0034 D11: al registrar una compra de STOCK/ETF precarga sus cierres diarios, después del
 * commit y fuera del hilo de la petición. Una falla no toca el registro del usuario: la gráfica
 * descarga lo que falte al abrirse. En una importación masiva el candado por símbolo (D9) y la
 * cobertura hacen que solo el primer evento de cada símbolo descargue.
 */
@Component
@ConditionalOnProperty(
    name = "portfolio.price-history.prewarm-on-registration.enabled",
    havingValue = "true",
    matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class PriceHistoryPrewarmOnTransactionListener {

  private final PrewarmPriceHistoryUseCase prewarm;

  @Async("priceHistoryPrewarmExecutor")
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void onTransactionRegistered(TransactionRegisteredEvent event) {
    try {
      prewarm.prewarm(
          event.assetSymbol(),
          event.assetType(),
          event.mic(),
          event.currency(),
          event.operationDate());
    } catch (RuntimeException ex) {
      log.warn(
          "No se precargaron los cierres de {}: {}",
          event.assetSymbol(),
          ex.getClass().getSimpleName());
    }
  }
}
