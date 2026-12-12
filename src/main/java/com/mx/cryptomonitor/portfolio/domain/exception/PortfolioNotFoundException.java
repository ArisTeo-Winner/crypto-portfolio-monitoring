package com.mx.cryptomonitor.portfolio.domain.exception;

public class PortfolioNotFoundException extends RuntimeException {
  public PortfolioNotFoundException(String message) {
    super(message);
  }
}
