package com.mx.cryptomonitor.portfolio.application.dto.request;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;

public record ReorderPortfoliosRequest(@NotEmpty List<UUID> ids) {}
