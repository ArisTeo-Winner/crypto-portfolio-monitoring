package com.mx.cryptomonitor.portfolio.application.dto.request;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIconType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreatePortfolioRequest(
    @NotBlank @Size(max = 40) String name,
    @NotNull @Valid IconRequest icon,
    @NotNull @Min(1) @Max(12) Integer colorToken) {

  public record IconRequest(@NotNull PortfolioIconType type, @Size(max = 16) String emoji) {}
}
