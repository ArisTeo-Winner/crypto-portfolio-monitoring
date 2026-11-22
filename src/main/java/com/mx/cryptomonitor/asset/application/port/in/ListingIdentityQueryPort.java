package com.mx.cryptomonitor.asset.application.port.in;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Identidad ya resuelta del listado de una operación (ADR-0040 F2). Lo usa {@code transaction} al
 * registrar, para sellar la operación en el acto cuando el listado ya se conoce. Solo lee la base:
 * nunca llama a un proveedor.
 */
public interface ListingIdentityQueryPort {

  Optional<ListingIdentity> findResolved(String symbol, String exchange, String currency);

  /**
   * Ticker en la bolsa local de los listados resueltos de un mercado, solo de los que lo tienen
   * distinto al nuestro: en el SIC, {@code MELI} → {@code MELIN} y {@code NVDA} → {@code NVDA*}.
   *
   * @param compositeCode mercado compuesto ({@code MM} para México)
   * @return símbolo en mayúsculas → ticker local; sin entrada si no se conoce
   */
  Map<String, String> findLocalTickers(String compositeCode, Collection<String> symbols);

  /**
   * @param mic puede ser null en EUA si no se pudo saber la bolsa primaria
   */
  record ListingIdentity(
      String compositeCode,
      String mic,
      String quoteCurrency,
      String compositeFigi,
      String shareClassFigi) {}
}
