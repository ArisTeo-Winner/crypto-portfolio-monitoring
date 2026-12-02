package com.mx.cryptomonitor.ratebook.domain.exception;

import java.util.List;

/**
 * Cuerpo que no cumple el contrato (400, ADR-0047 D3, D4): campo desconocido, tasa enviada como
 * número flotante en lugar de texto decimal, JSON mal formado o campo obligatorio ausente.
 */
public class RatebookBadRequestException extends RuntimeException {

  private final List<String> errors;

  public RatebookBadRequestException(List<String> errors) {
    super("El cuerpo no cumple el contrato del tarifario");
    this.errors = List.copyOf(errors);
  }

  public List<String> getErrors() {
    return errors;
  }
}
