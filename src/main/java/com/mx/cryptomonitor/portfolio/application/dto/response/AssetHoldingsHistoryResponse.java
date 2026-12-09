package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.util.List;

import com.mx.cryptomonitor.portfolio.domain.model.TimeValuePoint;

/**
 * Historial del valor de la posición de un activo (títulos × cierre de cada día) y sus operaciones.
 *
 * @param currency moneda en la que vienen {@code series} y el precio de {@code markers}: la base
 *     del usuario si se pidió y se pudo convertir (ADR-0044 F3); si no, la del listado. Null solo
 *     en resultados armados con el constructor anterior
 */
public record AssetHoldingsHistoryResponse(
    List<TimeValuePoint> series, List<AssetHistoryMarkerResponse> markers, String currency) {

  /** Compat: sin moneda declarada. */
  public AssetHoldingsHistoryResponse(
      List<TimeValuePoint> series, List<AssetHistoryMarkerResponse> markers) {
    this(series, markers, null);
  }
}
