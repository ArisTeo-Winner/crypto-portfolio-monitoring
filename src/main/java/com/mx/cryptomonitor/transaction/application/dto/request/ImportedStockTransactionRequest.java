package com.mx.cryptomonitor.transaction.application.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Alta de una operacion de acciones importada desde un broker, con el desglose crudo de friccion
 * (comision, fees) tal como lo reporta el comprobante. El calculo del costo neto y la validacion se
 * hacen dentro del modulo transaction; este DTO solo transporta los datos crudos desde el import.
 */
public record ImportedStockTransactionRequest(
    String assetSymbol,
    String assetName,
    boolean buy,
    BigDecimal quantity,
    BigDecimal pricePerUnit,
    OffsetDateTime transactionDate,
    // ADR-0013: binomio del evento de operacion (wall-clock de la plaza + nombre IANA de la zona).
    LocalDateTime localExecutionTime,
    String executionZoneId,
    String notes,
    String exchange,
    String broker,
    String currency,
    BigDecimal principalAmount,
    BigDecimal commission,
    BigDecimal transactionFee,
    BigDecimal otherFees,
    BigDecimal netAmount,
    ImportedBrokerKind brokerKind,
    // ADR-0045 D8: fecha de liquidación del comprobante; null si no la trae (GBM).
    LocalDate settlementDate,
    // ADR-0047 F0: tasa de comisión impresa en el comprobante, como fracción (0.0020 = 0.20 %);
    // null = la configurada.
    BigDecimal commissionRate,
    UUID portfolioId) {

  /** Compat: sin portfolioId (transición B4 / tests). */
  public ImportedStockTransactionRequest(
      String assetSymbol,
      String assetName,
      boolean buy,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      OffsetDateTime transactionDate,
      LocalDateTime localExecutionTime,
      String executionZoneId,
      String notes,
      String exchange,
      String broker,
      String currency,
      BigDecimal principalAmount,
      BigDecimal commission,
      BigDecimal transactionFee,
      BigDecimal otherFees,
      BigDecimal netAmount,
      ImportedBrokerKind brokerKind,
      LocalDate settlementDate,
      BigDecimal commissionRate) {
    this(
        assetSymbol,
        assetName,
        buy,
        quantity,
        pricePerUnit,
        transactionDate,
        localExecutionTime,
        executionZoneId,
        notes,
        exchange,
        broker,
        currency,
        principalAmount,
        commission,
        transactionFee,
        otherFees,
        netAmount,
        brokerKind,
        settlementDate,
        commissionRate,
        null);
  }

  /** Compat: sin tasa impresa. */
  public ImportedStockTransactionRequest(
      String assetSymbol,
      String assetName,
      boolean buy,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      OffsetDateTime transactionDate,
      LocalDateTime localExecutionTime,
      String executionZoneId,
      String notes,
      String exchange,
      String broker,
      String currency,
      BigDecimal principalAmount,
      BigDecimal commission,
      BigDecimal transactionFee,
      BigDecimal otherFees,
      BigDecimal netAmount,
      ImportedBrokerKind brokerKind,
      LocalDate settlementDate) {
    this(
        assetSymbol,
        assetName,
        buy,
        quantity,
        pricePerUnit,
        transactionDate,
        localExecutionTime,
        executionZoneId,
        notes,
        exchange,
        broker,
        currency,
        principalAmount,
        commission,
        transactionFee,
        otherFees,
        netAmount,
        brokerKind,
        settlementDate,
        null);
  }

  /** Compat: sin fecha de liquidación. */
  public ImportedStockTransactionRequest(
      String assetSymbol,
      String assetName,
      boolean buy,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      OffsetDateTime transactionDate,
      LocalDateTime localExecutionTime,
      String executionZoneId,
      String notes,
      String exchange,
      String broker,
      String currency,
      BigDecimal principalAmount,
      BigDecimal commission,
      BigDecimal transactionFee,
      BigDecimal otherFees,
      BigDecimal netAmount,
      ImportedBrokerKind brokerKind) {
    this(
        assetSymbol,
        assetName,
        buy,
        quantity,
        pricePerUnit,
        transactionDate,
        localExecutionTime,
        executionZoneId,
        notes,
        exchange,
        broker,
        currency,
        principalAmount,
        commission,
        transactionFee,
        otherFees,
        netAmount,
        brokerKind,
        null);
  }
}
