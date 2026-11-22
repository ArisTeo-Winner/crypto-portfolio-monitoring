package com.mx.cryptomonitor.marketdata.application.port.out;

import java.time.LocalDate;

/**
 * Símbolos dados de baja que la cadena de cotización ya no consulta (ADR-0040 F1), y el registro de
 * qué símbolos se verificaron hace poco contra la referencia de tickers.
 *
 * <p>Es de mejor esfuerzo, como {@link UnknownSymbolPort}: una falla del almacén se comporta como
 * "no dado de baja" y como "no verificar", y nunca interrumpe una cotización.
 */
public interface DelistedSymbolPort {

  boolean isDelisted(String symbol);

  void markDelisted(String symbol, LocalDate delistedOn);

  /**
   * Reserva la verificación de un símbolo. Devuelve {@code false} si ya se verificó dentro del
   * intervalo configurado o si se alcanzó el tope de verificaciones por día.
   */
  boolean claimCheck(String symbol);

  /** Libera una reserva cuando la verificación no obtuvo respuesta, para reintentarla después. */
  void releaseCheck(String symbol);
}
