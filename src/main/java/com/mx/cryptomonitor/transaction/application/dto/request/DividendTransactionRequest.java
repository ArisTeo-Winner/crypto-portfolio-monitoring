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

public record DividendTransactionRequest(
    @NotBlank String assetSymbol,
    String assetName,
    @NotBlank String assetType,
    @NotNull @Positive BigDecimal amount,
    OffsetDateTime transactionDate,
    LocalDate exDividendDate,
    String dividendType,
    BigDecimal taxWithheld,
    String broker,
    String currency,
    String exchange,
    BigDecimal amountPerShare,
    // ADR-0013: hora del comprobante en la plaza, sin zona; gana sobre transactionDate. Estricto:
    // con "Z" u offset seria un instante y se rechaza.
    @JsonFormat(lenient = OptBoolean.FALSE) LocalDateTime localExecutionTime,
    // ADR-0045 F3: neto recibido del comprobante (despues de retencion), opcional.
    @Positive BigDecimal settledAmount,
    UUID portfolioId) {

  /** Compat: sin portfolioId (transición B4 / tests). */
  public DividendTransactionRequest(
      String assetSymbol,
      String assetName,
      String assetType,
      BigDecimal amount,
      OffsetDateTime transactionDate,
      LocalDate exDividendDate,
      String dividendType,
      BigDecimal taxWithheld,
      String broker,
      String currency,
      String exchange,
      BigDecimal amountPerShare,
      LocalDateTime localExecutionTime,
      BigDecimal settledAmount) {
    this(
        assetSymbol,
        assetName,
        assetType,
        amount,
        transactionDate,
        exDividendDate,
        dividendType,
        taxWithheld,
        broker,
        currency,
        exchange,
        amountPerShare,
        localExecutionTime,
        settledAmount,
        null);
  }

  /** Compat: sin neto del comprobante. */
  public DividendTransactionRequest(
      String assetSymbol,
      String assetName,
      String assetType,
      BigDecimal amount,
      OffsetDateTime transactionDate,
      LocalDate exDividendDate,
      String dividendType,
      BigDecimal taxWithheld,
      String broker,
      String currency,
      String exchange,
      BigDecimal amountPerShare,
      LocalDateTime localExecutionTime) {
    this(
        assetSymbol,
        assetName,
        assetType,
        amount,
        transactionDate,
        exDividendDate,
        dividendType,
        taxWithheld,
        broker,
        currency,
        exchange,
        amountPerShare,
        localExecutionTime,
        null);
  }

  public DividendTransactionRequest(
      String assetSymbol,
      String assetName,
      String assetType,
      BigDecimal amount,
      OffsetDateTime transactionDate,
      LocalDate exDividendDate,
      String dividendType,
      BigDecimal taxWithheld,
      String broker,
      String currency,
      String exchange,
      BigDecimal amountPerShare) {
    this(
        assetSymbol,
        assetName,
        assetType,
        amount,
        transactionDate,
        exDividendDate,
        dividendType,
        taxWithheld,
        broker,
        currency,
        exchange,
        amountPerShare,
        (LocalDateTime) null);
  }
}
