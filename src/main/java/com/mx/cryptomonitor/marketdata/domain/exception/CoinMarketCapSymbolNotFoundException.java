package com.mx.cryptomonitor.marketdata.domain.exception;

/**
 * CoinMarketCap no conoce el símbolo (ADR-0036). Es la única falla del primario que detiene la
 * cadena de respaldos: CoinMarketCap cubre más monedas que Kraken y Coinbase. Hereda de {@link
 * CoinMarketCapInvalidParamException} para que el endpoint público siga respondiendo 400.
 */
public class CoinMarketCapSymbolNotFoundException extends CoinMarketCapInvalidParamException {

  public CoinMarketCapSymbolNotFoundException(String message) {
    super(message);
  }
}
