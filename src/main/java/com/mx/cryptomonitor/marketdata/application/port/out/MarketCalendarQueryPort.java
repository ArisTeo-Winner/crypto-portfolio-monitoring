package com.mx.cryptomonitor.marketdata.application.port.out;

import java.time.Instant;
import java.util.Optional;

/**
 * Sesión de mercado de un listado según su bolsa (ADR-0040 F4): NYSE para las bolsas de EUA, BMV
 * para el SIC y la BMV. Lo consume {@code portfolio} para mostrar, por posición, si su mercado está
 * abierto, cerrado o en feriado, sin acoplarse al enum interno {@code Market}.
 */
public interface MarketCalendarQueryPort {

  /**
   * @param mic bolsa del listado; si es null se deduce por {@code quoteCurrency} (USD → EUA, MXN →
   *     BMV)
   * @return vacío si la bolsa no tiene calendario (cripto, bonos, bolsas extranjeras)
   */
  Optional<MarketSession> sessionFor(String mic, String quoteCurrency);

  /**
   * @param market código del calendario ({@code NYSE}, {@code BMV})
   * @param phase {@code OPEN}, {@code PRE_MARKET}, {@code AFTER_HOURS} o {@code CLOSED}
   * @param reasonCode motivo de la fase, p. ej. {@code HOLIDAY} o {@code WEEKEND}
   * @param nextChangeType {@code OPEN} o {@code CLOSE}: qué pasa en {@code nextChangeAt}
   */
  record MarketSession(
      String market,
      String phase,
      String reasonCode,
      boolean open,
      Instant nextChangeAt,
      String nextChangeType) {}
}
