package com.mx.cryptomonitor.portfolio.domain.exception;

public class PortfolioLimitReachedException extends RuntimeException {
  public PortfolioLimitReachedException(String message) {
    super(message);
  }
}
