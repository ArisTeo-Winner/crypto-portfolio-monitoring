package com.mx.cryptomonitor.statementimport.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

public record ParsedConfirmationRow(
    String symbol,
    String securityName,
    String action,
    BigDecimal quantity,
    BigDecimal price,
    LocalDate tradeDate,
    LocalTime executionTime,
    BigDecimal principalAmount,
    BigDecimal commission,
    BigDecimal transactionFee,
    BigDecimal otherFees,
    BigDecimal netAmount,
    // ADR-0045 D8: fecha de liquidación del renglón; null si no viene.
    LocalDate settleDate) {

  /** Compat: sin fecha de liquidación. */
  public ParsedConfirmationRow(
      String symbol,
      String securityName,
      String action,
      BigDecimal quantity,
      BigDecimal price,
      LocalDate tradeDate,
      LocalTime executionTime,
      BigDecimal principalAmount,
      BigDecimal commission,
      BigDecimal transactionFee,
      BigDecimal otherFees,
      BigDecimal netAmount) {
    this(
        symbol,
        securityName,
        action,
        quantity,
        price,
        tradeDate,
        executionTime,
        principalAmount,
        commission,
        transactionFee,
        otherFees,
        netAmount,
        null);
  }
}
