package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * @param marketStatus estado del valor en su plaza según el catálogo (ADR-0040 F1): {@code ACTIVE},
 *     {@code DELISTED}, {@code MUTED_BY_MERGER}, {@code BANKRUPT} o {@code SUSPENDED}. Con {@code
 *     DELISTED}, {@code currentValue} es el último valor con precio válido, del momento {@code
 *     lastUpdated}
 * @param delistedOn fecha de baja si {@code marketStatus = DELISTED} y se conoce; si no, {@code
 *     null}
 * @param marketSession sesión del mercado del listado de la posición (ADR-0040 F4): NYSE para las
 *     bolsas de EUA, BMV para el SIC; {@code null} si el activo no cotiza en bolsa o su listado aún
 *     no se identifica
 */
public record PortfolioEntryResponse(
    UUID portfolioEntryId,
    UUID userId,
    String assetSymbol,
    String assetType,
    BigDecimal totalQuantity,
    BigDecimal totalInvested,
    BigDecimal averagePricePerUnit,
    BigDecimal lastTransactionPrice,
    BigDecimal currentValue,
    BigDecimal totalProfitLoss,
    LocalDateTime lastUpdated,
    LocalDateTime createdAt,
    LocalDateTime updatedAt,
    MoneyPresentation presentation,
    String marketStatus,
    LocalDate delistedOn,
    MarketSessionView marketSession,
    List<PortfolioBreakdownItem> portfolios) {

  /** Compat: sin desglose por portafolio (vista de portafolio único o callers previos). */
  public PortfolioEntryResponse(
      UUID portfolioEntryId,
      UUID userId,
      String assetSymbol,
      String assetType,
      BigDecimal totalQuantity,
      BigDecimal totalInvested,
      BigDecimal averagePricePerUnit,
      BigDecimal lastTransactionPrice,
      BigDecimal currentValue,
      BigDecimal totalProfitLoss,
      LocalDateTime lastUpdated,
      LocalDateTime createdAt,
      LocalDateTime updatedAt,
      MoneyPresentation presentation,
      String marketStatus,
      LocalDate delistedOn,
      MarketSessionView marketSession) {
    this(
        portfolioEntryId,
        userId,
        assetSymbol,
        assetType,
        totalQuantity,
        totalInvested,
        averagePricePerUnit,
        lastTransactionPrice,
        currentValue,
        totalProfitLoss,
        lastUpdated,
        createdAt,
        updatedAt,
        presentation,
        marketStatus,
        delistedOn,
        marketSession,
        null);
  }

  /**
   * @param market calendario ({@code NYSE}, {@code BMV})
   * @param phase {@code OPEN}, {@code PRE_MARKET}, {@code AFTER_HOURS} o {@code CLOSED}
   * @param reasonCode motivo, p. ej. {@code HOLIDAY}, {@code WEEKEND}, {@code AFTER_CLOSE}
   * @param nextChangeAt próxima apertura o cierre (UTC)
   * @param nextChangeType {@code OPEN} o {@code CLOSE}
   */
  public record MarketSessionView(
      String market,
      String phase,
      String reasonCode,
      boolean open,
      Instant nextChangeAt,
      String nextChangeType) {}

  /** Compat: con estado de plaza (ADR-0040 F1) y sin sesión de mercado. */
  public PortfolioEntryResponse(
      UUID portfolioEntryId,
      UUID userId,
      String assetSymbol,
      String assetType,
      BigDecimal totalQuantity,
      BigDecimal totalInvested,
      BigDecimal averagePricePerUnit,
      BigDecimal lastTransactionPrice,
      BigDecimal currentValue,
      BigDecimal totalProfitLoss,
      LocalDateTime lastUpdated,
      LocalDateTime createdAt,
      LocalDateTime updatedAt,
      MoneyPresentation presentation,
      String marketStatus,
      LocalDate delistedOn) {
    this(
        portfolioEntryId,
        userId,
        assetSymbol,
        assetType,
        totalQuantity,
        totalInvested,
        averagePricePerUnit,
        lastTransactionPrice,
        currentValue,
        totalProfitLoss,
        lastUpdated,
        createdAt,
        updatedAt,
        presentation,
        marketStatus,
        delistedOn,
        null);
  }

  /** Compat: proyeccion con envelope de presentacion (ADR-0010) y sin estado de plaza. */
  public PortfolioEntryResponse(
      UUID portfolioEntryId,
      UUID userId,
      String assetSymbol,
      String assetType,
      BigDecimal totalQuantity,
      BigDecimal totalInvested,
      BigDecimal averagePricePerUnit,
      BigDecimal lastTransactionPrice,
      BigDecimal currentValue,
      BigDecimal totalProfitLoss,
      LocalDateTime lastUpdated,
      LocalDateTime createdAt,
      LocalDateTime updatedAt,
      MoneyPresentation presentation) {
    this(
        portfolioEntryId,
        userId,
        assetSymbol,
        assetType,
        totalQuantity,
        totalInvested,
        averagePricePerUnit,
        lastTransactionPrice,
        currentValue,
        totalProfitLoss,
        lastUpdated,
        createdAt,
        updatedAt,
        presentation,
        null,
        null);
  }

  /**
   * Compat: proyeccion base sin envelope de presentacion (ADR-0010) => {@code presentation=null}.
   */
  public PortfolioEntryResponse(
      UUID portfolioEntryId,
      UUID userId,
      String assetSymbol,
      String assetType,
      BigDecimal totalQuantity,
      BigDecimal totalInvested,
      BigDecimal averagePricePerUnit,
      BigDecimal lastTransactionPrice,
      BigDecimal currentValue,
      BigDecimal totalProfitLoss,
      LocalDateTime lastUpdated,
      LocalDateTime createdAt,
      LocalDateTime updatedAt) {
    this(
        portfolioEntryId,
        userId,
        assetSymbol,
        assetType,
        totalQuantity,
        totalInvested,
        averagePricePerUnit,
        lastTransactionPrice,
        currentValue,
        totalProfitLoss,
        lastUpdated,
        createdAt,
        updatedAt,
        null,
        null,
        null);
  }
}
