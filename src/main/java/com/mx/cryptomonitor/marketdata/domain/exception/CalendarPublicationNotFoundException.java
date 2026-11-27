package com.mx.cryptomonitor.marketdata.domain.exception;

/** Publicación o ajuste inexistente en ese mercado: 404. */
public class CalendarPublicationNotFoundException extends RuntimeException {

  public CalendarPublicationNotFoundException(String detail) {
    super(detail);
  }
}
