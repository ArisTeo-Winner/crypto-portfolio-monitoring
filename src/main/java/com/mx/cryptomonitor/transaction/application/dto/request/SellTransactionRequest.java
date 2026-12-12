package com.mx.cryptomonitor.transaction.application.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record SellTransactionRequest(
    @NotBlank(message = "El simbolo del activo no puede estar vacio") String assetSymbol,
    @NotBlank(message = "El tipo de activo no puede estar vacio") String assetType,
    @NotNull(message = "La cantidad no puede ser nula")
        @Positive(message = "La cantidad debe ser mayor que cero")
        BigDecimal quantity,
    @NotNull(message = "El precio por unidad no puede ser nulo")
        @Positive(message = "El precio por unidad debe ser mayor que cero")
        BigDecimal pricePerUnit,
    @PositiveOrZero(message = "La comision no puede ser negativa") BigDecimal fee,
    OffsetDateTime transactionDate,
    @Size(max = 255, message = "Las notas no pueden exceder 255 caracteres") String notes,
    String assetName,
    String exchange,
    String broker,
    String currency,
    BigDecimal faceValue,
    LocalDate maturityDate,
    BigDecimal couponRate,
    Boolean autoReinvestment,
    @PositiveOrZero(message = "La comision no puede ser negativa") BigDecimal brokerCommission,
    @PositiveOrZero(message = "El IVA no puede ser negativo") BigDecimal brokerIva,
    @PositiveOrZero(message = "Otros cargos no pueden ser negativos") BigDecimal otherFees,
    // ADR-0013: hora del comprobante en la plaza, sin zona; gana sobre transactionDate. Estricto:
    // con "Z" u offset seria un instante y se rechaza.
    @JsonFormat(lenient = OptBoolean.FALSE) LocalDateTime localExecutionTime,
    // ADR-0045 D1: total liquidado del comprobante, opcional. Si viene, es el costo (compra) o lo
    // recibido (venta) y la comision mostrada se ajusta para cuadrar con el.
    @Positive(message = "El total liquidado debe ser mayor que cero") BigDecimal settledAmount,
    UUID portfolioId) {

  /** Compat: sin portfolioId (transición B4 / tests). */
  public SellTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      OffsetDateTime transactionDate,
      String notes,
      String assetName,
      String exchange,
      String broker,
      String currency,
      BigDecimal faceValue,
      LocalDate maturityDate,
      BigDecimal couponRate,
      Boolean autoReinvestment,
      BigDecimal brokerCommission,
      BigDecimal brokerIva,
      BigDecimal otherFees,
      LocalDateTime localExecutionTime,
      BigDecimal settledAmount) {
    this(
        assetSymbol,
        assetType,
        quantity,
        pricePerUnit,
        fee,
        transactionDate,
        notes,
        assetName,
        exchange,
        broker,
        currency,
        faceValue,
        maturityDate,
        couponRate,
        autoReinvestment,
        brokerCommission,
        brokerIva,
        otherFees,
        localExecutionTime,
        settledAmount,
        null);
  }

  /** Compat: sin total liquidado. */
  public SellTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      OffsetDateTime transactionDate,
      String notes,
      String assetName,
      String exchange,
      String broker,
      String currency,
      BigDecimal faceValue,
      LocalDate maturityDate,
      BigDecimal couponRate,
      Boolean autoReinvestment,
      BigDecimal brokerCommission,
      BigDecimal brokerIva,
      BigDecimal otherFees,
      LocalDateTime localExecutionTime) {
    this(
        assetSymbol,
        assetType,
        quantity,
        pricePerUnit,
        fee,
        transactionDate,
        notes,
        assetName,
        exchange,
        broker,
        currency,
        faceValue,
        maturityDate,
        couponRate,
        autoReinvestment,
        brokerCommission,
        brokerIva,
        otherFees,
        localExecutionTime,
        null);
  }

  public SellTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      OffsetDateTime transactionDate,
      String notes,
      String assetName,
      String exchange,
      String broker,
      String currency,
      BigDecimal faceValue,
      LocalDate maturityDate,
      BigDecimal couponRate,
      Boolean autoReinvestment,
      BigDecimal brokerCommission,
      BigDecimal brokerIva,
      BigDecimal otherFees) {
    this(
        assetSymbol,
        assetType,
        quantity,
        pricePerUnit,
        fee,
        transactionDate,
        notes,
        assetName,
        exchange,
        broker,
        currency,
        faceValue,
        maturityDate,
        couponRate,
        autoReinvestment,
        brokerCommission,
        brokerIva,
        otherFees,
        (LocalDateTime) null);
  }

  /**
   * Constructor de compatibilidad: alta sin desglose de comision/IVA (import GBM legado, tests). El
   * split queda en {@code null} y el desglose de friccion cae a la vista gruesa ({@code
   * totalFrictionCost == fee}).
   */
  public SellTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      BigDecimal fee,
      OffsetDateTime transactionDate,
      String notes,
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
        quantity,
        pricePerUnit,
        fee,
        transactionDate,
        notes,
        assetName,
        exchange,
        broker,
        currency,
        faceValue,
        maturityDate,
        couponRate,
        autoReinvestment,
        null,
        null,
        null);
  }
}
