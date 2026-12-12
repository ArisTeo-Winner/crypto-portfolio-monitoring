package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.util.UUID;

/** Desglose por portafolio de una posición consolidada en Overview (FDR-04). */
public record PortfolioBreakdownItem(UUID portfolioId, String quantity, String marketValue) {}
