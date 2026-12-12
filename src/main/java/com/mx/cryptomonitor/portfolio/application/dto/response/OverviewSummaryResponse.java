package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.math.BigDecimal;

/** Total consolidado de Overview en GET /me/portfolios (FDR-03, I1). */
public record OverviewSummaryResponse(
    BigDecimal marketValue, String currency, int includedCount, int totalCount) {}
