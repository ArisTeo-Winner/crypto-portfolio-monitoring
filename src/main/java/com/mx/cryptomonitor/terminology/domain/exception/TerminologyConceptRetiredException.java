package com.mx.cryptomonitor.terminology.domain.exception;

/** Concepto retirado: 410 {@code TERMINOLOGY_CONCEPT_RETIRED} con {@code replacedBy} (FDR-03). */
public class TerminologyConceptRetiredException extends RuntimeException {

  private final String replacedBy;

  public TerminologyConceptRetiredException(String replacedBy) {
    super("El concepto fue retirado.");
    this.replacedBy = replacedBy;
  }

  public String getReplacedBy() {
    return replacedBy;
  }
}
