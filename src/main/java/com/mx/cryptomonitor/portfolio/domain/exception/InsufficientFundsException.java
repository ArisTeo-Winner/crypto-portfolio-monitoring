package com.mx.cryptomonitor.portfolio.domain.exception;

import java.math.BigDecimal;

public class InsufficientFundsException extends RuntimeException {

  private final BigDecimal available;

  public InsufficientFundsException(String message) {
    this(message, null);
  }

  public InsufficientFundsException(String message, BigDecimal available) {
    super(message);
    this.available = available;
  }

  public BigDecimal getAvailable() {
    return available;
  }
}
