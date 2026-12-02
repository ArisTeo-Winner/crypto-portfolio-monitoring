package com.mx.cryptomonitor.ratebook.domain.exception;

import java.util.List;

/** Captura del tarifario que no cumple las reglas de ADR-0047 D4: 422 con cada violación. */
public class RatebookValidationException extends RuntimeException {

  private final List<String> errors;

  public RatebookValidationException(List<String> errors) {
    super("El tarifario capturado no es válido");
    this.errors = List.copyOf(errors);
  }

  public List<String> getErrors() {
    return errors;
  }
}
