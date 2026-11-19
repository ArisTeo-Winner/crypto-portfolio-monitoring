package com.mx.cryptomonitor.marketdata.domain.exception;

/**
 * CoinMarketCap rechazó la llave o el plan (401, 402, 403): llave revocada, plan vencido o cuota
 * agotada (ADR-0036). No significa que el símbolo no exista, así que la cadena pasa al respaldo.
 * Hereda de {@link CoinMarketCapServerException} para que el endpoint público siga respondiendo
 * 502.
 */
public class CoinMarketCapAccessException extends CoinMarketCapServerException {

  public CoinMarketCapAccessException(String message) {
    super(message);
  }
}
