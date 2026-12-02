package com.mx.cryptomonitor.portfolio.application.service;

import java.time.LocalDate;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.portfolio.application.port.in.PrewarmPriceHistoryUseCase;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;

import lombok.RequiredArgsConstructor;

/**
 * ADR-0034 D11: pide al almacén la cobertura de la compra recién registrada, desde su fecha hasta
 * la última sesión terminada. El almacén guarda datos de mercado, no del usuario, así que basta el
 * mercado de esta compra. Con el almacén apagado no hace nada.
 */
@Service
@RequiredArgsConstructor
public class PriceHistoryPrewarmService implements PrewarmPriceHistoryUseCase {

  private final ObjectProvider<DailyPriceHistoryStore> store;

  @Override
  public void prewarm(
      String symbol, String assetType, String mic, String currency, LocalDate from) {
    DailyPriceHistoryStore dailyPriceStore = store.getIfAvailable();
    if (dailyPriceStore == null || from == null || assetType == null || assetType.isBlank()) {
      return;
    }
    PriceListing.ofPurchase(symbol, AssetType.from(assetType), mic, currency)
        .ifPresent(listing -> dailyPriceStore.prewarm(listing, from));
  }
}
