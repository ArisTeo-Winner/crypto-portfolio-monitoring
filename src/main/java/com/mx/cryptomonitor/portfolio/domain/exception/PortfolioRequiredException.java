package com.mx.cryptomonitor.portfolio.domain.exception;

public class PortfolioRequiredException extends RuntimeException {
  public PortfolioRequiredException(String message) {
    super(message);
  }
}
