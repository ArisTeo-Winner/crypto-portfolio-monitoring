package com.mx.cryptomonitor.portfolio.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SetLastActivePortfolioRequest(@NotBlank @Size(max = 36) String portfolioId) {}
