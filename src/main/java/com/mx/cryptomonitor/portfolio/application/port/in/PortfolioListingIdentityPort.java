package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.UUID;

/**
 * Sella la identidad del listado en una posición (ADR-0040 F2). Lo llama {@code transaction}, que
 * es quien sabe en qué listados se hicieron las operaciones de la posición.
 *
 * <p>Si las operaciones de una posición vienen de listados distintos (MELI comprado en NASDAQ y en
 * el SIC), solo se sella el instrumento ({@code shareClassFigi}) y el listado queda en null: la
 * posición sigue siendo una por símbolo.
 */
public interface PortfolioListingIdentityPort {

  void updateListingIdentity(
      UUID portfolioEntryId,
      String shareClassFigi,
      String compositeFigi,
      String mic,
      String quoteCurrency);
}
