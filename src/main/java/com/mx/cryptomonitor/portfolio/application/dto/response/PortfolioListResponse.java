package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.util.List;

public record PortfolioListResponse(
    List<PortfolioResponse> items,
    int total,
    int max,
    OverviewSummaryResponse overview,
    MoneyPresentation presentation) {

  /** Compat: sin overview/presentation (tests previos). */
  public PortfolioListResponse(List<PortfolioResponse> items, int total, int max) {
    this(items, total, max, null, null);
  }
}
