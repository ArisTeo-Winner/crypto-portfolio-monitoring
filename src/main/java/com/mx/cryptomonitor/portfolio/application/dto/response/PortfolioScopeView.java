package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.util.UUID;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;

/** Eco del alcance resuelto por el servidor (FDRS §2.2). */
public record PortfolioScopeView(String kind, UUID portfolioId) {

  public static PortfolioScopeView from(PortfolioScope scope) {
    if (scope == null || scope.isOverview()) {
      return new PortfolioScopeView("OVERVIEW", null);
    }
    return new PortfolioScopeView("PORTFOLIO", scope.portfolioIdOrNull());
  }
}
