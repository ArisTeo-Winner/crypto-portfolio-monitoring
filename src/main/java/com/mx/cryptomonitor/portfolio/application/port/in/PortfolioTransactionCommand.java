package com.mx.cryptomonitor.portfolio.application.port.in;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * @param currency moneda de la operación; define a qué posición pertenece (ADR-0032 D2). null = USD
 * @param portfolioId portafolio destino (ADR-0052). null en transición resuelve al predeterminado.
 */
public record PortfolioTransactionCommand(
    String assetSymbol,
    String assetType,
    String transactionType,
    String transferType,
    BigDecimal quantity,
    BigDecimal totalValue,
    BigDecimal pricePerUnit,
    String currency,
    UUID portfolioId) {

  /** Compat: sin portfolioId (transición / tests). */
  public PortfolioTransactionCommand(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      String currency) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        currency,
        null);
  }

  /** Compat: sin moneda (USD) ni portfolioId. */
  public PortfolioTransactionCommand(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        null,
        null);
  }
}
