package com.mx.cryptomonitor.marketdata.application.port.out;

import java.time.LocalDate;

import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

/**
 * Un testigo del calendario de mercado (ADR-0042 D1): cada fuente es un adaptador y la decisión la
 * toma el conciliador con toda la evidencia, no el primero que responda.
 *
 * <p>Una fuente que falla lanza excepción: la ingesta la aísla y conserva lo que esa fuente había
 * dicho antes. Devolver un {@link HolidaySnapshot} vacío con cobertura significa "revisé y no hay
 * festivos", y borra lo que la fuente había dicho en ese rango.
 */
public interface HolidayCalendarSource {

  HolidaySource source();

  SourceKind kind();

  boolean supports(Market market);

  HolidaySnapshot observe(Market market, LocalDate from, LocalDate to);

  /** Qué tipo de testigo es; documenta su alcance y su peso (ADR-0042 D1). */
  enum SourceKind {
    /** Calendario de la bolsa publicado por un proveedor (FMP, Finnhub, Massive). */
    EXCHANGE_PROVIDER,
    /** Calendario de país, que solo coincide con la bolsa tomando festivos y días bancarios. */
    COUNTRY_CALENDAR,
    /** Reglas en código ({@code BmvHolidayRules}). */
    RULES,
    /** Hechos ocurridos que prueban si hubo sesión (FIX de Banxico). */
    EVIDENCE
  }
}
