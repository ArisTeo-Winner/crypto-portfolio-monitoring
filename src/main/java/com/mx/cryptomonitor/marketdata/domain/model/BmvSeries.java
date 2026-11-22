package com.mx.cryptomonitor.marketdata.domain.model;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Nombre de una emisora de la BMV como lo pide DataBursatil: con su serie exacta (ADR-0041).
 *
 * <ul>
 *   <li>Serie en el nombre: {@code BIMBOA}, {@code AMXB}. Con asterisco DataBursatil responde 400.
 *   <li>Serie única y valores del SIC: {@code WALMEX*}, {@code NVDA*}. Sin asterisco, 400.
 *   <li>Valores del SIC con otra serie: {@code MELI} es {@code MELIN}. Ese no se deduce del
 *       símbolo; viene del ticker local del listado (ADR-0040, {@code security_listing}).
 * </ul>
 *
 * <p>El símbolo que registra el usuario o que trae la búsqueda no dice cuál de las dos es, así que
 * se piden las dos formas en la misma llamada: DataBursatil responde solo la que existe (verificado
 * el 2026-11-21 con {@code WALMEX,WALMEX*} y {@code BIMBOA,BIMBOA*}). Solo aplica a la BMV; los
 * valores de EUA nunca pasan por aquí.
 */
public final class BmvSeries {

  private BmvSeries() {}

  /** Formas en que DataBursatil puede conocer la emisora; una sola si ya trae asterisco. */
  public static List<String> candidates(String symbol) {
    String upper = symbol.trim().toUpperCase(Locale.ROOT);
    return upper.endsWith("*") ? List.of(upper) : List.of(upper, upper + "*");
  }

  /** Con el ticker local ya conocido se pide solo ese; si no, las dos formas del símbolo. */
  public static List<String> candidates(String symbol, String localTicker) {
    return localTicker == null || localTicker.isBlank()
        ? candidates(symbol)
        : List.of(localTicker.trim().toUpperCase(Locale.ROOT));
  }

  /** La cotización de la emisora, sea cual sea la forma con que respondió DataBursatil. */
  public static Optional<BmvQuote> pick(Map<String, BmvQuote> quotes, String symbol) {
    return pick(quotes, candidates(symbol));
  }

  /** La primera de las formas pedidas que respondió DataBursatil. */
  public static Optional<BmvQuote> pick(Map<String, BmvQuote> quotes, List<String> candidates) {
    if (quotes == null || quotes.isEmpty()) {
      return Optional.empty();
    }
    return candidates.stream().map(quotes::get).filter(Objects::nonNull).findFirst();
  }

  /** Símbolo sin el asterisco de serie: {@code WALMEX*} → {@code WALMEX}. */
  public static String base(String symbol) {
    String upper = symbol.trim().toUpperCase(Locale.ROOT);
    return upper.endsWith("*") ? upper.substring(0, upper.length() - 1) : upper;
  }
}
