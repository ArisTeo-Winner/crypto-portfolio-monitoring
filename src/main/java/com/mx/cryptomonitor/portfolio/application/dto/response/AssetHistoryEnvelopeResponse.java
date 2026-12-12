package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.util.List;

/**
 * Historial de un activo con su moneda declarada (ADR-0044 F3 / ADR-0052 FDR-08), con {@code meta}
 * + {@code series} + {@code markers}.
 */
public record AssetHistoryEnvelopeResponse(
    Meta meta,
    List<PortfolioHistoryPointResponse> series,
    List<AssetHistoryMarkerResponse> markers) {

  /** Lo que representa cada punto de la serie. */
  public static final String POSITION_VALUE = "POSITION_VALUE";

  public record Meta(
      String symbol,
      String range,
      String currency,
      String valueKind,
      String measure,
      int points,
      MoneyPresentation presentation,
      PortfolioScopeView scope) {

    /** Compat: sin measure/scope explícito (ADR-0044 F3 previo a FDR-08). */
    public Meta(
        String symbol,
        String range,
        String currency,
        String valueKind,
        int points,
        MoneyPresentation presentation) {
      this(symbol, range, currency, valueKind, valueKind, points, presentation, null);
    }
  }
}
