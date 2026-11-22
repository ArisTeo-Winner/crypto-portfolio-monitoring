package com.mx.cryptomonitor.marketdata.application.port.out;

import java.util.Optional;

/**
 * Ticker de un valor en la bolsa de un mercado, cuando difiere del nuestro: MercadoLibre en la BMV
 * es {@code MELIN} y NVIDIA es {@code NVDA*} (ADR-0040, identidad de listados). Solo lee la base.
 */
@FunctionalInterface
public interface LocalTickerPort {

  LocalTickerPort NONE = (ticker, compositeCode) -> Optional.empty();

  /**
   * @param compositeCode mercado compuesto ({@code MM} para México)
   */
  Optional<String> localTicker(String ticker, String compositeCode);
}
