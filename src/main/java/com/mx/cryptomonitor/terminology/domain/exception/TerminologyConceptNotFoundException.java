package com.mx.cryptomonitor.terminology.domain.exception;

/** Concepto inexistente: 404 {@code TERMINOLOGY_CONCEPT_NOT_FOUND} (FDR-03). */
public class TerminologyConceptNotFoundException extends RuntimeException {

  public TerminologyConceptNotFoundException() {
    super("El concepto no existe.");
  }
}
