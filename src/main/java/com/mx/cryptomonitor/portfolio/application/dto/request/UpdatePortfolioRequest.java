package com.mx.cryptomonitor.portfolio.application.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record UpdatePortfolioRequest(
    @Size(max = 40) String name,
    @Valid CreatePortfolioRequest.IconRequest icon,
    @Min(1) @Max(12) Integer colorToken,
    Boolean includeInOverview) {}
