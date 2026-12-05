package com.mx.cryptomonitor.terminology.domain.model;

import java.util.List;
import java.util.Objects;

/** Concepto financiero con ID estable {@code fin.*} y todas sus variantes (ADR-0049 D2). */
public record Concept(
    String id,
    ConceptStatus status,
    String conceptVersion,
    String replacedBy,
    ConceptComputation computation,
    List<String> notEquivalentTo,
    List<ConceptVariant> variants) {

  public Concept {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(conceptVersion, "conceptVersion");
    Objects.requireNonNull(computation, "computation");
    notEquivalentTo = notEquivalentTo == null ? List.of() : List.copyOf(notEquivalentTo);
    variants = variants == null ? List.of() : List.copyOf(variants);
  }
}
