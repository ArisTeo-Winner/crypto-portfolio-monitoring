package com.mx.cryptomonitor.marketdata.domain.model;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;

/**
 * Monedas que cotizan en subunidades (ADR-0040 F3). Londres cotiza casi todo en peniques: EODHD y
 * AlphaVantage devuelven 102.6 para una acción de £1.026, sin decir la moneda. La conversión se
 * hace en el borde, en el adaptador, para que el resto del sistema solo vea la moneda de
 * liquidación.
 */
public final class QuoteCurrencyScale {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  // subunidad → moneda de liquidación (factor 1/100 en todos los casos)
  private static final Map<String, String> SUBUNITS =
      Map.of("GBX", "GBP", "ZAC", "ZAR", "ILA", "ILS");

  private QuoteCurrencyScale() {}

  /** Moneda de liquidación: {@code GBX} → {@code GBP}; las demás quedan igual. */
  public static String settlementCurrency(String quoteCurrency) {
    String code = normalize(quoteCurrency);
    if (code == null) {
      return null;
    }
    return SUBUNITS.getOrDefault(code, code);
  }

  /** Precio en moneda de liquidación: 102.6 GBX → 1.026 GBP. */
  public static BigDecimal toSettlement(BigDecimal price, String quoteCurrency) {
    if (price == null) {
      return null;
    }
    String code = normalize(quoteCurrency);
    if (code != null && SUBUNITS.containsKey(code)) {
      return price.divide(HUNDRED).stripTrailingZeros();
    }
    return price;
  }

  // "GBp" y "ZAc" son la forma habitual de escribir la subunidad, y en mayúsculas "GBp" se vuelve
  // "GBP" (libras): se reconocen antes de normalizar.
  private static String normalize(String currency) {
    if (currency == null || currency.isBlank()) {
      return null;
    }
    String trimmed = currency.trim();
    if ("GBp".equals(trimmed)) {
      return "GBX";
    }
    if ("ZAc".equals(trimmed)) {
      return "ZAC";
    }
    return trimmed.toUpperCase(Locale.ROOT);
  }
}
