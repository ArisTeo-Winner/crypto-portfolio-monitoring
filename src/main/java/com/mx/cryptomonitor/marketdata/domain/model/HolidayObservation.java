package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Lo que una fuente dijo sobre un día (ADR-0042 D1). {@code earlyClose} solo con {@link
 * HolidayVerdict#EARLY_CLOSE}, en hora local del mercado.
 */
public record HolidayObservation(
    Market market,
    LocalDate date,
    HolidaySource source,
    HolidayVerdict verdict,
    LocalTime earlyClose,
    String name) {

  public static HolidayObservation closed(
      Market market, LocalDate date, HolidaySource source, String name) {
    return new HolidayObservation(market, date, source, HolidayVerdict.CLOSED, null, name);
  }

  public static HolidayObservation open(Market market, LocalDate date, HolidaySource source) {
    return new HolidayObservation(market, date, source, HolidayVerdict.OPEN, null, null);
  }
}
