package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.math.BigDecimal;

/**
 * Resumen agregado del portafolio para el alcance activo (ADR-0014 F4 / ADR-0052): el desglose
 * Price / Income / Total Return, sin la serie temporal.
 */
public record PortfolioSummaryResponse(
    BigDecimal costBasis,
    BigDecimal allTimeProfit,
    BigDecimal allTimeProfitPercent,
    BigDecimal dividendIncome,
    BigDecimal totalReturn,
    BigDecimal totalReturnPercent,
    BigDecimal realizedPnl,
    BigDecimal unrealizedPnl,
    MoneyPresentation presentation,
    PortfolioScopeView scope) {

  /** Compat: sin eco de scope (tests previos a ADR-0052). */
  public PortfolioSummaryResponse(
      BigDecimal costBasis,
      BigDecimal allTimeProfit,
      BigDecimal allTimeProfitPercent,
      BigDecimal dividendIncome,
      BigDecimal totalReturn,
      BigDecimal totalReturnPercent,
      BigDecimal realizedPnl,
      BigDecimal unrealizedPnl,
      MoneyPresentation presentation) {
    this(
        costBasis,
        allTimeProfit,
        allTimeProfitPercent,
        dividendIncome,
        totalReturn,
        totalReturnPercent,
        realizedPnl,
        unrealizedPnl,
        presentation,
        null);
  }
}
