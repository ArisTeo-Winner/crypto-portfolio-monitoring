package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIconType;

public record PortfolioResponse(
    UUID id,
    String name,
    IconView icon,
    int colorToken,
    boolean isDefault,
    boolean includeInOverview,
    int sortOrder,
    OffsetDateTime createdAt,
    long transactionCount,
    long positionCount,
    PortfolioSummarySnapshot summary) {

  /** Compat: sin summary (tests unitarios o mocks). */
  public PortfolioResponse(
      UUID id,
      String name,
      IconView icon,
      int colorToken,
      boolean isDefault,
      boolean includeInOverview,
      int sortOrder,
      OffsetDateTime createdAt,
      long transactionCount,
      long positionCount) {
    this(
        id,
        name,
        icon,
        colorToken,
        isDefault,
        includeInOverview,
        sortOrder,
        createdAt,
        transactionCount,
        positionCount,
        null);
  }

  public record IconView(PortfolioIconType type, String emoji) {}
}
