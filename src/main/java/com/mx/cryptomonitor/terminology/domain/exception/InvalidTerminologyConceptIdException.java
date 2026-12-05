package com.mx.cryptomonitor.terminology.domain.exception;

/**
 * ID de concepto fuera de la convención {@code fin.*}: 400 {@code TERMINOLOGY_INVALID_CONCEPT_ID},
 * antes de consultar el catálogo (ADR-0049 D4, S4 acordado con el frontend).
 */
public class InvalidTerminologyConceptIdException extends RuntimeException {

  public InvalidTerminologyConceptIdException() {
    super("El ID del concepto no tiene el formato fin.<espacio>.<nombre>.");
  }
}
