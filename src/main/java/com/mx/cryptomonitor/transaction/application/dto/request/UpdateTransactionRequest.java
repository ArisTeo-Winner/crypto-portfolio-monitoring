package com.mx.cryptomonitor.transaction.application.dto.request;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record UpdateTransactionRequest(
    @NotBlank(message = "El simbolo del activo no puede estar vacio") String assetSymbol,
    @NotBlank(message = "El tipo de activo no puede estar vacio") String assetType,
    @NotNull(message = "La cantidad no puede ser nula")
        @Positive(message = "La cantidad debe ser mayor que cero")
        BigDecimal quantity,
    @Positive(message = "El precio por unidad debe ser mayor que cero") BigDecimal pricePerUnit,
    OffsetDateTime transactionDate,
    @PositiveOrZero(message = "La comision no puede ser negativa") BigDecimal fee,
    @Size(max = 255, message = "Las notas no pueden exceder 255 caracteres") String notes,
    @Pattern(
            regexp = "TRANSFER_IN|TRANSFER_OUT",
            message = "El tipo de transferencia debe ser TRANSFER_IN o TRANSFER_OUT")
        String transferType,
    // Desglose de friccion GBM (paridad con el alta, ADR-0005): absolutos leidos del comprobante.
    // Mutuamente excluyentes con fee: si viene cualquiera, el backend deriva fee e ignora fee
    // plano.
    @PositiveOrZero(message = "La comision del broker no puede ser negativa")
        BigDecimal brokerCommission,
    @PositiveOrZero(message = "El IVA no puede ser negativo") BigDecimal brokerIva,
    @PositiveOrZero(message = "Otros cargos no pueden ser negativos") BigDecimal otherFees,
    // ADR-0013: hora del comprobante en la plaza, sin zona; gana sobre transactionDate. Estricto:
    // con "Z" u offset seria un instante y se rechaza.
    @JsonFormat(lenient = OptBoolean.FALSE) LocalDateTime localExecutionTime,
    // ADR-0045 D6: total liquidado del comprobante, opcional. Si la edicion cambia cantidad, precio
    // o comision y no lo trae, el neto guardado se borra.
    @Positive(message = "El total liquidado debe ser mayor que cero") BigDecimal settledAmount,
    UUID portfolioId) {

  /** Compat: sin portfolioId (tests / clientes previos). */
  public UpdateTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes,
      String transferType,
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
        transactionDate,
        fee,
        notes,
        transferType,
        brokerCommission,
        brokerIva,
        otherFees,
        localExecutionTime,
        settledAmount,
        null);
  }

  /** Compat: sin total liquidado. */
  public UpdateTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes,
      String transferType,
      BigDecimal brokerCommission,
      BigDecimal brokerIva,
      BigDecimal otherFees,
      LocalDateTime localExecutionTime) {
    this(
        assetSymbol,
        assetType,
        quantity,
        pricePerUnit,
        transactionDate,
        fee,
        notes,
        transferType,
        brokerCommission,
        brokerIva,
        otherFees,
        localExecutionTime,
        null);
  }

  public UpdateTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes,
      String transferType,
      BigDecimal brokerCommission,
      BigDecimal brokerIva,
      BigDecimal otherFees) {
    this(
        assetSymbol,
        assetType,
        quantity,
        pricePerUnit,
        transactionDate,
        fee,
        notes,
        transferType,
        brokerCommission,
        brokerIva,
        otherFees,
        (LocalDateTime) null);
  }

  /** Forma sin desglose (fee plano): delega al canonico con split nulo. */
  public UpdateTransactionRequest(
      String assetSymbol,
      String assetType,
      BigDecimal quantity,
      BigDecimal pricePerUnit,
      OffsetDateTime transactionDate,
      BigDecimal fee,
      String notes,
      String transferType) {
    this(
        assetSymbol,
        assetType,
        quantity,
        pricePerUnit,
        transactionDate,
        fee,
        notes,
        transferType,
        null,
        null,
        null);
  }
}
