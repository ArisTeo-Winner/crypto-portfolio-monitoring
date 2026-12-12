package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.time.OffsetDateTime;
import java.util.UUID;

public record DeletePortfolioResponse(UUID id, OffsetDateTime deletedAt) {}
