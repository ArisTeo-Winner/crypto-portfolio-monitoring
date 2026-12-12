package com.mx.cryptomonitor.portfolio.domain.model;

import java.util.UUID;

/** Alcance resuelto de una consulta de portafolio (ADR-0052): vista consolidada o espacio UUID. */
public sealed interface PortfolioScope permits PortfolioScope.Overview, PortfolioScope.Workspace {

  String OVERVIEW_LITERAL = "overview";

  static PortfolioScope overview() {
    return Overview.INSTANCE;
  }

  static PortfolioScope workspace(UUID portfolioId) {
    return new Workspace(portfolioId);
  }

  default boolean isOverview() {
    return this instanceof Overview;
  }

  default UUID portfolioIdOrNull() {
    return this instanceof Workspace ws ? ws.portfolioId() : null;
  }

  default String headerValue() {
    return this instanceof Workspace ws ? ws.portfolioId().toString() : OVERVIEW_LITERAL;
  }

  enum Overview implements PortfolioScope {
    INSTANCE
  }

  record Workspace(UUID portfolioId) implements PortfolioScope {
    public Workspace {
      if (portfolioId == null) {
        throw new IllegalArgumentException("portfolioId cannot be null");
      }
    }
  }
}
