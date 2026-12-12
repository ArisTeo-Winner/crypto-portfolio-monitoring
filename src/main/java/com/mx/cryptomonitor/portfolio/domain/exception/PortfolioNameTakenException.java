package com.mx.cryptomonitor.portfolio.domain.exception;

public class PortfolioNameTakenException extends RuntimeException {
  public PortfolioNameTakenException(String message) {
    super(message);
  }
}
