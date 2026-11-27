package com.mx.cryptomonitor.marketdata.domain.exception;

import java.util.List;

/** Captura del calendario que no cumple las reglas (ADR-0043 D4): 422 con cada violación. */
public class CalendarPublicationValidationException extends RuntimeException {

  private final List<String> errors;

  public CalendarPublicationValidationException(List<String> errors) {
    super("El calendario capturado no es válido");
    this.errors = List.copyOf(errors);
  }

  public List<String> getErrors() {
    return errors;
  }
}
