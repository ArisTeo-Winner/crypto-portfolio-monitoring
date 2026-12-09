package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Instantánea inmutable del catálogo: versión vigente, conceptos ordenados por ID y términos
 * prohibidos. El orden por ID hace que el paquete serializado sea idéntico byte a byte (FDR-02).
 */
public record TerminologyCatalog(
    SemanticVersion version,
    SortedMap<String, Concept> concepts,
    List<ForbiddenTerm> forbiddenTerms) {

  public TerminologyCatalog {
    concepts = Collections.unmodifiableSortedMap(new TreeMap<>(concepts));
    forbiddenTerms = List.copyOf(forbiddenTerms);
  }

  public static TerminologyCatalog of(
      SemanticVersion version, Map<String, Concept> concepts, List<ForbiddenTerm> forbiddenTerms) {
    return new TerminologyCatalog(version, new TreeMap<>(concepts), forbiddenTerms);
  }
}
