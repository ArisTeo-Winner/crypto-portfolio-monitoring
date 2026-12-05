package com.mx.cryptomonitor.terminology.domain.exception;

import java.util.List;

/** Contexto de terminología inválido: 400 {@code TERMINOLOGY_INVALID_CONTEXT} (FDR-01). */
public class InvalidTerminologyContextException extends RuntimeException {

  private final List<String> errors;

  public InvalidTerminologyContextException(List<String> errors) {
    super("El contexto de terminología no es válido.");
    this.errors = List.copyOf(errors);
  }

  public List<String> getErrors() {
    return errors;
  }
}
