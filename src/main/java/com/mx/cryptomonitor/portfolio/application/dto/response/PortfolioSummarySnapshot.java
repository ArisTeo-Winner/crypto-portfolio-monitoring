package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.math.BigDecimal;

/** Totales ligeros por portafolio para la barra lateral (FDR-01). */
public record PortfolioSummarySnapshot(
    BigDecimal marketValue,
    String currency,
    BigDecimal change24hPercent,
    BigDecimal unrealizedPnlPercent) {}
