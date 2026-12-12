package com.mx.cryptomonitor.transaction.application.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record TransactionRequest(
    @NotBlank(message = "El simbolo del activo no puede estar vacio") String assetSymbol,
    @NotNull(message = "El tipo de activo no puede estar vacio") AssetType assetType,
    @NotBlank(message = "El tipo de transaccion no puede estar vacio") String transactionType,
    @Positive(message = "La cantidad debe ser mayor que cero") BigDecimal quantity,
    @NotNull(message = "El precio por unidad no puede ser nulo") BigDecimal pricePerUnit,
    @NotNull(message = "El valor total no puede ser nulo") BigDecimal totalValue,
    OffsetDateTime transactionDate,
    BigDecimal fee,
    String notes,
    String transferType,
    String assetName,
    String exchange,
    String broker,
    String currency,
    BigDecimal faceValue,
    LocalDate maturityDate,
    BigDecimal couponRate,
    Boolean autoReinvestment,
    // ADR-0013: hora del comprobante en la plaza, sin zona; gana sobre transactionDate. Estricto:
    // con "Z" u offset seria un instante y se rechaza.
    @JsonFormat(lenient = OptBoolean.FALSE) LocalDateTime localExecutionTime,
    UUID portfolioId) {

  public TransactionRequest(
      String assetSymbol,
      AssetType assetType,
      String transactionType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal totalValue,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes,
      String transferType,
      String assetName,
      String exchange,
      String broker,
      String currency,
      BigDecimal faceValue,
      LocalDate maturityDate,
      BigDecimal couponRate,
      Boolean autoReinvestment,
      LocalDateTime localExecutionTime) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        quantity,
        pricePerUnit,
        totalValue,
        transactionDate,
        fee,
        notes,
        transferType,
        assetName,
        exchange,
        broker,
        currency,
        faceValue,
        maturityDate,
        couponRate,
        autoReinvestment,
        localExecutionTime,
        null);
  }

  public TransactionRequest(
      String assetSymbol,
      AssetType assetType,
      String transactionType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal totalValue,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes,
      String transferType,
      String assetName,
      String exchange,
      String broker,
      String currency,
      BigDecimal faceValue,
      LocalDate maturityDate,
      BigDecimal couponRate,
      Boolean autoReinvestment) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        quantity,
        pricePerUnit,
        totalValue,
        transactionDate,
        fee,
        notes,
        transferType,
        assetName,
        exchange,
        broker,
        currency,
        faceValue,
        maturityDate,
        couponRate,
        autoReinvestment,
        null);
  }

  public TransactionRequest(
      String assetSymbol,
      AssetType assetType,
      String transactionType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal totalValue,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        quantity,
        pricePerUnit,
        totalValue,
        transactionDate,
        fee,
        notes,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  public TransactionRequest(
      String assetSymbol,
      AssetType assetType,
      String transactionType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal totalValue,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes,
      String transferType) {
    this(
        assetSymbol,
        assetType,
        transactionType,
        quantity,
        pricePerUnit,
        totalValue,
        transactionDate,
        fee,
        notes,
        transferType,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
