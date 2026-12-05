package com.mx.cryptomonitor.terminology.application.dto.response;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Concepto completo para herramientas internas, pruebas de contrato y el glosario de Tolgee
 * (FDR-03). Incluye borradores con su {@code status}; las pantallas usan el paquete.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ConceptDetailResponse(
    String id,
    String status,
    String conceptVersion,
    String replacedBy,
    Computation computation,
    List<String> notEquivalentTo,
    List<Variant> variants,
    List<Forbidden> forbiddenTerms) {

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Computation(String method, List<String> sourceFields, Boolean inflationAdjusted) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Variant(
      String locale,
      String region,
      String assetClass,
      String domain,
      String level,
      String label,
      @JsonProperty("short") String shortLabel,
      String definition) {}

  /** {@code scope}: {@code allText} o {@code labelOnly}. */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Forbidden(String locale, String region, String term, String scope) {}
}
