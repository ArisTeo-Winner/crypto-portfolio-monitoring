package com.mx.cryptomonitor.marketdata.domain.model;

import java.util.Optional;

/**
 * Tipos de corporate action soportados por el framework (ADR-0014). Cada tipo tiene su tabla de
 * detalle 1:1 (split_detail, dividend_detail, merger_detail, ...) o usa el raw_payload de la base
 * para la cola larga.
 *
 * <p>Este enum es la única fuente de la correspondencia código → concepto de terminología (ADR-0050
 * D3 y su enmienda C1): un DTO que muestre el tipo lo acompaña con {@code <campo>ConceptId}. Un
 * tipo sin concepto todavía no tiene nombre gobernado; se le asigna cuando se quiera mostrar.
 */
public enum CorporateActionType {
  SPLIT("fin.corporateAction.split"),
  DIVIDEND(null),
  MERGER(null),
  TENDER_OFFER(null),
  DELISTING(null),
  BANKRUPTCY(null),
  SPINOFF(null);

  private final String conceptId;

  CorporateActionType(String conceptId) {
    this.conceptId = conceptId;
  }

  public Optional<String> conceptId() {
    return Optional.ofNullable(conceptId);
  }
}
