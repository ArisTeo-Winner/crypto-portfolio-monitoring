package com.mx.cryptomonitor.portfolio.domain.exception;

public class PortfolioIdempotencyConflictException extends RuntimeException {
  public PortfolioIdempotencyConflictException(String message) {
    super(message);
  }
}
