package com.mx.cryptomonitor.marketdata.application.port.out;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Tipo de cambio USD/MXN aplicable a una fecha de operacion (trade-date FX, ADR-0009). Devuelve el
 * FIX de esa fecha o, si no hubo publicacion (fin de semana/feriado), el FIX vigente mas reciente
 * anterior. Vacio solo si no hay ningun dato disponible ni fallback.
 */
public interface FxRateHistoryPort {

  Optional<BigDecimal> usdMxnRateOn(LocalDate date);

  /**
   * FIX publicado en cada día hábil de {@code [from, to]}, más el vigente anterior a {@code from}
   * para cubrir un inicio en fin de semana. Para un día sin publicación se toma el anterior ({@code
   * floorEntry}). Pensado para convertir una serie diaria completa sin consultar día por día.
   */
  default NavigableMap<LocalDate, BigDecimal> usdMxnRatesBetween(LocalDate from, LocalDate to) {
    NavigableMap<LocalDate, BigDecimal> rates = new TreeMap<>();
    for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
      LocalDate date = day;
      usdMxnRateOn(date).ifPresent(rate -> rates.put(date, rate));
    }
    return rates;
  }
}
