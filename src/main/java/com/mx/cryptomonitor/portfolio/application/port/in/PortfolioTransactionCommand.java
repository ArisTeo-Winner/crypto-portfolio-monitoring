package com.mx.cryptomonitor.portfolio.application.port.in;

import java.math.BigDecimal;

/**
 * @param currency moneda de la operación; define a qué posición pertenece (ADR-0032 D2). null = USD
 */
public record PortfolioTransactionCommand(
    String assetSymbol,
    String assetType,
    String transactionType,
    String transferType,
    BigDecimal quantity,
    BigDecimal totalValue,
    BigDecimal pricePerUnit,
    String currency) {

  /** Compat: sin moneda (USD). */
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
        null);
  }
}
