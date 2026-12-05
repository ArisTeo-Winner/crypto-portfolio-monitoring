package com.mx.cryptomonitor.terminology.application.dto.response;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Paquete de términos por contexto (FDR-01). Forma fijada por el JSON Schema {@code
 * docs/contracts/terminology/terminology-bundle.v1.schema.json}: los campos requeridos siempre van
 * presentes, con {@code null} explícito, porque el BFF los valida con Zod.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record TerminologyBundleResponse(String version, Context context, Map<String, Term> terms) {

  /** Ordenado por ID: dos respuestas de la misma versión y contexto son idénticas (FDR-02). */
  public TerminologyBundleResponse {
    terms = Collections.unmodifiableSortedMap(new TreeMap<>(terms));
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Context(
      String locale, String region, String domain, String assetClass, String level) {}

  /**
   * {@code status} es {@code approved} o {@code deprecated}: el paquete sigue sirviendo un término
   * obsoleto para no romper pantallas, y {@code replacedBy} dice a qué concepto migrar.
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Term(
      String label,
      @JsonProperty("short") String shortLabel,
      String definition,
      String conceptVersion,
      String status,
      String replacedBy,
      ResolvedFrom resolvedFrom) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record ResolvedFrom(String locale, String region, String assetClass, String level) {}
}
