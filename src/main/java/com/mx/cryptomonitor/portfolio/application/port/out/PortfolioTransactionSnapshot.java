package com.mx.cryptomonitor.portfolio.application.port.out;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record PortfolioTransactionSnapshot(
    String assetSymbol,
    String assetType,
    String transactionType,
    String transferType,
    BigDecimal quantity,
    BigDecimal totalValue,
    BigDecimal pricePerUnit,
    BigDecimal fee,
    BigDecimal realizedPnl,
    OffsetDateTime transactionDate,
    String currency,
    BigDecimal taxWithheld,
    // Campos de renta fija (ADR-0018): necesarios para valuar por devengo un bono a descuento.
    // null en activos que no son bonos; el valuador de devengo se salta la posicion si quedan null.
    LocalDate maturityDate,
    BigDecimal faceValue,
    BigDecimal couponRate,
    // ADR-0040 F5: bolsa del listado (F2) para decidir la jurisdicción fiscal. null si aún no se
    // identifica o el activo no cotiza en bolsa.
    String mic,
    // ADR-0045 D2: efectivo de la operación ya resuelto por el ledger (Transaction.settledCash):
    // lo que salió en una compra y lo que entró en una venta, rescate o dividendo (neto de
    // retención). Es el costo o lo recibido; portfolio no lo vuelve a armar con precio y comisión.
    BigDecimal settledCash,
    // ADR-0052: portafolio dueño de la transacción (nullable en snapshots armados a mano).
    UUID portfolioId) {

  public PortfolioTransactionSnapshot {
    if (settledCash == null) {
      settledCash = derivedCash(transactionType, totalValue, fee, taxWithheld);
    }
  }

  /** Compat: sin portfolioId (snapshots previos a ADR-0052). */
  public PortfolioTransactionSnapshot(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      BigDecimal realizedPnl,
      OffsetDateTime transactionDate,
      String currency,
      BigDecimal taxWithheld,
      LocalDate maturityDate,
      BigDecimal faceValue,
      BigDecimal couponRate,
      String mic,
      BigDecimal settledCash) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        fee,
        realizedPnl,
        transactionDate,
        currency,
        taxWithheld,
        maturityDate,
        faceValue,
        couponRate,
        mic,
        settledCash,
        null);
  }

  /**
   * Compat: sin efectivo resuelto (antes de ADR-0045). Lo deriva como el ledger sin neto del
   * comprobante; solo lo usan los snapshots armados a mano (pruebas).
   */
  public PortfolioTransactionSnapshot(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      BigDecimal realizedPnl,
      OffsetDateTime transactionDate,
      String currency,
      BigDecimal taxWithheld,
      LocalDate maturityDate,
      BigDecimal faceValue,
      BigDecimal couponRate,
      String mic) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        fee,
        realizedPnl,
        transactionDate,
        currency,
        taxWithheld,
        maturityDate,
        faceValue,
        couponRate,
        mic,
        null);
  }

  // Mismo camino derivado que Transaction.settledCash sin neto del comprobante; solo para snapshots
  // que no traen el valor resuelto.
  private static BigDecimal derivedCash(
      String transactionType, BigDecimal totalValue, BigDecimal fee, BigDecimal taxWithheld) {
    String type =
        transactionType == null ? "" : transactionType.trim().toUpperCase(java.util.Locale.ROOT);
    BigDecimal total = totalValue != null ? totalValue : BigDecimal.ZERO;
    BigDecimal charges = fee != null ? fee : BigDecimal.ZERO;
    return switch (type) {
      case "BUY" -> total.add(charges);
      case "SELL", "REDEEM" -> total.subtract(charges);
      case "DIVIDEND" -> total
          .subtract(charges)
          .subtract(taxWithheld != null ? taxWithheld : BigDecimal.ZERO);
      default -> BigDecimal.ZERO;
    };
  }

  /** Compat: sin bolsa del listado (antes de ADR-0040 F5). */
  public PortfolioTransactionSnapshot(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      BigDecimal realizedPnl,
      OffsetDateTime transactionDate,
      String currency,
      BigDecimal taxWithheld,
      LocalDate maturityDate,
      BigDecimal faceValue,
      BigDecimal couponRate) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        fee,
        realizedPnl,
        transactionDate,
        currency,
        taxWithheld,
        maturityDate,
        faceValue,
        couponRate,
        null);
  }

  /** Compat: sin campos de bono (maturityDate/faceValue/couponRate => null). */
  public PortfolioTransactionSnapshot(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      BigDecimal realizedPnl,
      OffsetDateTime transactionDate,
      String currency,
      BigDecimal taxWithheld) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        fee,
        realizedPnl,
        transactionDate,
        currency,
        taxWithheld,
        null,
        null,
        null);
  }

  /** Compat: sin {@code taxWithheld} (queda null => sin retencion de dividendo, ADR-0014 F4). */
  public PortfolioTransactionSnapshot(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      BigDecimal realizedPnl,
      OffsetDateTime transactionDate,
      String currency) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        fee,
        realizedPnl,
        transactionDate,
        currency,
        null);
  }

  /** Compat: sin {@code currency} (queda null => sin conversion FX). */
  public PortfolioTransactionSnapshot(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      BigDecimal realizedPnl,
      OffsetDateTime transactionDate) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        fee,
        realizedPnl,
        transactionDate,
        null,
        null);
  }

  /** Compat: sin {@code realizedPnl} ni {@code currency}. */
  public PortfolioTransactionSnapshot(
      String assetSymbol,
      String assetType,
      String transactionType,
      String transferType,
      BigDecimal quantity,
      BigDecimal totalValue,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      OffsetDateTime transactionDate) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        quantity,
        totalValue,
        pricePerUnit,
        fee,
        BigDecimal.ZERO,
        transactionDate,
        null,
        null);
  }
}
