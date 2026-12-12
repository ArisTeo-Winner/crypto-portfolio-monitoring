package com.mx.cryptomonitor.portfolio.application.dto.request;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record SetDefaultPortfolioRequest(@NotNull UUID portfolioId) {}
