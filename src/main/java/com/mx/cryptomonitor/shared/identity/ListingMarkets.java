package com.mx.cryptomonitor.shared.identity;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reglas para ubicar el listado de una operación a partir de la bolsa y la moneda que trae
 * (ADR-0040 F2). Vive en {@code shared} porque la usan {@code transaction} (al registrar) y {@code
 * asset} (al resolver el FIGI) sin depender uno del otro.
 *
 * <p>Dos niveles:
 *
 * <ul>
 *   <li><b>Mercado compuesto</b>: el código de país de OpenFIGI ({@code US}, {@code MM}, {@code
 *       LN}). Es el nivel del {@code composite_figi}, así que siempre se puede deducir de una
 *       operación en USD, MXN o libras.
 *   <li><b>MIC</b>: la bolsa del listado primario dentro de ese mercado ({@code XNAS}, {@code
 *       XNYS}, {@code XMEX}, {@code XLON}). En EUA no se puede deducir de la moneda: si la
 *       operación no dice la bolsa, el MIC llega al resolver el listado.
 * </ul>
 */
public final class ListingMarkets {

  public static final String US = "US";
  public static final String MX = "MM";
  public static final String UK = "LN";

  private static final Map<String, String> MIC_BY_EXCHANGE =
      Map.ofEntries(
          Map.entry("NASDAQ", "XNAS"),
          Map.entry("NASDAQGS", "XNAS"),
          Map.entry("NASDAQGM", "XNAS"),
          Map.entry("NASDAQCM", "XNAS"),
          Map.entry("NMS", "XNAS"),
          Map.entry("XNAS", "XNAS"),
          // Segmentos de Nasdaq (Global Select, Global Market, Capital Market): TwelveData lista
          // AAPL o MELI como XNGS. Son la misma bolsa que XNAS (ADR-0041).
          Map.entry("XNGS", "XNAS"),
          Map.entry("XNMS", "XNAS"),
          Map.entry("XNCM", "XNAS"),
          Map.entry("NYSE", "XNYS"),
          Map.entry("XNYS", "XNYS"),
          Map.entry("NYSEARCA", "ARCX"),
          Map.entry("ARCA", "ARCX"),
          Map.entry("ARCX", "ARCX"),
          Map.entry("NYSEAMERICAN", "XASE"),
          Map.entry("NYSEMKT", "XASE"),
          Map.entry("AMEX", "XASE"),
          Map.entry("XASE", "XASE"),
          Map.entry("BATS", "BATS"),
          Map.entry("CBOEBZX", "BATS"),
          // OTC Markets (Pink): ADRs no patrocinados y acciones extranjeras en dólares, p. ej.
          // BMBOY (Grupo Bimbo). Se cotizan con la cadena de EUA (ADR-0041).
          Map.entry("OTC", "PINX"),
          Map.entry("OTCMKTS", "PINX"),
          Map.entry("PINX", "PINX"),
          Map.entry("BMV", "XMEX"),
          Map.entry("XMEX", "XMEX"),
          Map.entry("LSE", "XLON"),
          Map.entry("LON", "XLON"),
          Map.entry("LONDON", "XLON"),
          Map.entry("XLON", "XLON"));

  private static final Map<String, String> COMPOSITE_BY_MIC =
      Map.ofEntries(
          Map.entry("XNAS", US),
          Map.entry("XNGS", US),
          Map.entry("XNMS", US),
          Map.entry("XNCM", US),
          Map.entry("XNYS", US),
          Map.entry("ARCX", US),
          Map.entry("XASE", US),
          Map.entry("BATS", US),
          Map.entry("PINX", US),
          Map.entry("XMEX", MX),
          Map.entry("XLON", UK));

  private static final Set<String> MX_ONLY_EXCHANGES = Set.of("SIC", "BIVA");
  private static final Set<String> POUND_CURRENCIES = Set.of("GBP", "GBX");

  private ListingMarkets() {}

  /**
   * Mercado compuesto donde se hizo la operación.
   *
   * <p>Una operación en pesos de un valor de EUA solo pudo hacerse en el SIC, así que MXN gana
   * sobre una bolsa de EUA. Al revés, DriveWealth etiqueta sus operaciones como "SIC" pero las
   * ejecuta en EUA y en dólares: "SIC" con USD es el mercado de EUA.
   */
  public static Optional<String> compositeCode(String exchange, String currency) {
    String ex = normalize(exchange);
    String cur = normalizeCurrency(currency);
    String mic = ex == null ? null : MIC_BY_EXCHANGE.get(ex);

    if ("MXN".equals(cur) && (mic == null || US.equals(COMPOSITE_BY_MIC.get(mic)))) {
      return Optional.of(MX);
    }
    if (mic != null) {
      return Optional.of(COMPOSITE_BY_MIC.get(mic));
    }
    if (ex != null && MX_ONLY_EXCHANGES.contains(ex)) {
      return Optional.of("USD".equals(cur) && "SIC".equals(ex) ? US : MX);
    }
    if (cur == null) {
      return Optional.empty();
    }
    if ("USD".equals(cur)) {
      return Optional.of(US);
    }
    if (POUND_CURRENCIES.contains(cur)) {
      return Optional.of(UK);
    }
    return Optional.empty();
  }

  /**
   * MIC que se puede afirmar con lo que trae la operación: la bolsa que dice, si es del mismo
   * mercado compuesto, o la única bolsa primaria de México y de Londres.
   */
  public static Optional<String> mic(String exchange, String currency) {
    Optional<String> composite = compositeCode(exchange, currency);
    if (composite.isEmpty()) {
      return Optional.empty();
    }
    String ex = normalize(exchange);
    String mic = ex == null ? null : MIC_BY_EXCHANGE.get(ex);
    if (mic != null && composite.get().equals(COMPOSITE_BY_MIC.get(mic))) {
      return Optional.of(mic);
    }
    return primaryMic(composite.get());
  }

  /** Bolsa primaria de un mercado compuesto cuando hay una sola; EUA tiene varias. */
  public static Optional<String> primaryMic(String compositeCode) {
    if (MX.equals(compositeCode)) {
      return Optional.of("XMEX");
    }
    if (UK.equals(compositeCode)) {
      return Optional.of("XLON");
    }
    return Optional.empty();
  }

  /**
   * Moneda en que cotiza el listado. Londres cotiza casi siempre en peniques (GBX), pero algunos
   * valores cotizan en libras o en dólares: si la operación lo dice, manda la operación.
   */
  public static Optional<String> quoteCurrency(String compositeCode, String currency) {
    if (US.equals(compositeCode)) {
      return Optional.of("USD");
    }
    if (MX.equals(compositeCode)) {
      return Optional.of("MXN");
    }
    if (UK.equals(compositeCode)) {
      String cur = normalizeCurrency(currency);
      return Optional.of(cur == null ? "GBX" : cur);
    }
    return Optional.empty();
  }

  /** Mercado compuesto al que pertenece un MIC conocido. */
  public static Optional<String> compositeCodeOfMic(String mic) {
    String m = normalize(mic);
    return m == null ? Optional.empty() : Optional.ofNullable(COMPOSITE_BY_MIC.get(m));
  }

  private static String normalize(String value) {
    if (value == null) {
      return null;
    }
    String v = value.replaceAll("[\\s_\\-]", "").toUpperCase(Locale.ROOT);
    return v.isEmpty() ? null : v;
  }

  private static String normalizeCurrency(String currency) {
    if (currency == null || currency.isBlank()) {
      return null;
    }
    String trimmed = currency.trim();
    if ("GBp".equals(trimmed)) {
      return "GBX";
    }
    return trimmed.toUpperCase(Locale.ROOT);
  }
}
