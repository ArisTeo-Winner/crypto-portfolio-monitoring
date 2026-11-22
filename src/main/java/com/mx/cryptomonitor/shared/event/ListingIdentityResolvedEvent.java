package com.mx.cryptomonitor.shared.event;

/**
 * El listado {@code (symbol, compositeCode)} ya tiene identidad (ADR-0040 F2). Lo publica {@code
 * asset}; {@code transaction} lo usa para sellar las operaciones de ese listado que aún no tienen
 * FIGI, y de ahí las posiciones.
 *
 * @param compositeCode mercado compuesto de OpenFIGI ({@code US}, {@code MM}, {@code LN})
 * @param mic bolsa del listado primario; puede ser null en EUA si no se pudo saber
 * @param localTicker ticker en la bolsa local cuando difiere del símbolo ({@code MELI} en México →
 *     {@code MELIN}, ADR-0032 D1); null si es el mismo o no se conoce
 */
public record ListingIdentityResolvedEvent(
    String symbol,
    String compositeCode,
    String mic,
    String quoteCurrency,
    String compositeFigi,
    String shareClassFigi,
    String localTicker) {

  /** Compat: sin ticker local. */
  public ListingIdentityResolvedEvent(
      String symbol,
      String compositeCode,
      String mic,
      String quoteCurrency,
      String compositeFigi,
      String shareClassFigi) {
    this(symbol, compositeCode, mic, quoteCurrency, compositeFigi, shareClassFigi, null);
  }
}
