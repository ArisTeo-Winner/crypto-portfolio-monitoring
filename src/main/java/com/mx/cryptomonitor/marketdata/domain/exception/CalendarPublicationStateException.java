package com.mx.cryptomonitor.marketdata.domain.exception;

/** Transición no permitida en el ciclo de vida (ADR-0043 D4): 409. */
public class CalendarPublicationStateException extends RuntimeException {

  public CalendarPublicationStateException(String detail) {
    super(detail);
  }
}
