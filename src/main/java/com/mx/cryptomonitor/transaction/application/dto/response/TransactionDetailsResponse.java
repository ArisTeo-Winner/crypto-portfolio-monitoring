package com.mx.cryptomonitor.transaction.application.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.mx.cryptomonitor.transaction.domain.model.AssetType;

public record TransactionDetailsResponse(
    UUID id,
    String assetSymbol,
    AssetType assetType,
    String transactionType,
    String transferType,
    OffsetDateTime transactionDate,
    BigDecimal quantity,
    BigDecimal pricePerUnit,
    BigDecimal grossAmount,
    BigDecimal fee,
    String feeCurrency,
    BigDecimal netAmount,
    String amountLabel,
    String notes,
    String source,
    String exchange,
    String status,
    FrictionBreakdownView frictionBreakdown,
    // ADR-0045: de donde salio el neto (BROKER_DOCUMENT, USER_ENTERED; null = calculado) y la fecha
    // de liquidacion del comprobante.
    String settledAmountSource,
    LocalDate settlementDate) {

  /** Compat: sin origen del neto ni fecha de liquidacion. */
  public TransactionDetailsResponse(
      UUID id,
      String assetSymbol,
      AssetType assetType,
      String transactionType,
      String transferType,
      OffsetDateTime transactionDate,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal grossAmount,
      BigDecimal fee,
      String feeCurrency,
      BigDecimal netAmount,
      String amountLabel,
      String notes,
      String source,
      String exchange,
      String status,
      FrictionBreakdownView frictionBreakdown) {
    this(
        id,
        assetSymbol,
        assetType,
        transactionType,
        transferType,
        transactionDate,
        quantity,
        pricePerUnit,
        grossAmount,
        fee,
        feeCurrency,
        netAmount,
        amountLabel,
        notes,
        source,
        exchange,
        status,
        frictionBreakdown,
        null,
        null);
  }
}
