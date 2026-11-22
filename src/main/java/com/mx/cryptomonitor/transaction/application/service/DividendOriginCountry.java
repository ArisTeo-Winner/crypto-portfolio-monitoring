package com.mx.cryptomonitor.transaction.application.service;

import com.mx.cryptomonitor.shared.identity.ListingMarkets;

/**
 * País de origen de un dividendo para su retención (ADR-0040 F5), deducido del listado que lo paga:
 * un dividendo en dólares de un listado de EUA lo paga una emisora de EUA (también si se tiene por
 * el SIC); uno en pesos de la BMV, una emisora mexicana. Null si el listado no es de EUA ni de
 * México.
 */
final class DividendOriginCountry {

  private DividendOriginCountry() {}

  static String of(String currency, String exchange) {
    return ListingMarkets.compositeCode(exchange, currency)
        .map(
            code ->
                switch (code) {
                  case ListingMarkets.US -> "US";
                  case ListingMarkets.MX -> "MX";
                  default -> null;
                })
        .orElse(null);
  }
}
