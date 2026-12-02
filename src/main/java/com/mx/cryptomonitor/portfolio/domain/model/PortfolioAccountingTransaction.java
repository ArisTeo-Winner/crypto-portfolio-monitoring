package com.mx.cryptomonitor.portfolio.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;

/**
 * @param settledCash efectivo de la operación (ADR-0045 D2), en la misma moneda que {@code
 *     grossValue}: lo que salió en una compra y lo que entró en una venta. Es el flujo de efectivo
 *     del MWR y el costo de los motores.
 */
public record PortfolioAccountingTransaction(
    Instant time,
    String assetSymbol,
    AssetType assetType,
    String transactionType,
    BigDecimal quantity,
    BigDecimal price,
    BigDecimal grossValue,
    BigDecimal fee,
    BigDecimal settledCash) {

  public PortfolioAccountingTransaction {
    if (settledCash == null) {
      settledCash = derivedCash(transactionType, grossValue, fee);
    }
  }

  /** Compat: sin efectivo resuelto; lo deriva como {@code bruto ± comisión}. */
  public PortfolioAccountingTransaction(
      Instant time,
      String assetSymbol,
      AssetType assetType,
      String transactionType,
      BigDecimal quantity,
      BigDecimal price,
      BigDecimal grossValue,
      BigDecimal fee) {
    this(time, assetSymbol, assetType, transactionType, quantity, price, grossValue, fee, null);
  }

  private static BigDecimal derivedCash(String type, BigDecimal grossValue, BigDecimal fee) {
    BigDecimal gross = grossValue != null ? grossValue : BigDecimal.ZERO;
    BigDecimal charges = fee != null ? fee : BigDecimal.ZERO;
    String normalized = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
    return switch (normalized) {
      case "BUY" -> gross.add(charges);
      case "SELL" -> gross.subtract(charges);
      default -> BigDecimal.ZERO;
    };
  }
}
