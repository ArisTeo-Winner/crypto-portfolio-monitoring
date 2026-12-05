package com.mx.cryptomonitor.terminology.domain.model;

import java.util.List;

/**
 * Cómo se calcula la cifra que nombra el concepto (FDR-03). Campos {@code null} cuando el concepto
 * no es una cifra (p. ej. {@code fin.portfolio}).
 */
public record ConceptComputation(
    String method, List<String> sourceFields, Boolean inflationAdjusted) {

  public ConceptComputation {
    sourceFields = sourceFields == null ? List.of() : List.copyOf(sourceFields);
  }
}
