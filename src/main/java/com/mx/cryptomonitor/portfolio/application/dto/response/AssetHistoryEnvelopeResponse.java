package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.util.List;

/**
 * Historial de un activo con su moneda declarada (ADR-0044 F3), con la misma forma que el de la
 * gráfica total: {@code meta} + {@code series}, más las operaciones del activo.
 *
 * @param series valor de la posición por día (títulos × cierre), en {@code meta.currency}
 * @param markers compras y ventas; su precio también va en {@code meta.currency}
 */
public record AssetHistoryEnvelopeResponse(
    Meta meta,
    List<PortfolioHistoryPointResponse> series,
    List<AssetHistoryMarkerResponse> markers) {

  /** Lo que representa cada punto de la serie. */
  public static final String POSITION_VALUE = "POSITION_VALUE";

  /**
   * @param currency moneda real de la serie y los precios: la base del usuario o, si no hubo tipo
   *     de cambio para convertir, la del listado
   * @param valueKind {@link #POSITION_VALUE}: valor de la posición, no precio por título (vale 0
   *     antes de la primera compra)
   * @param presentation contexto de presentación del usuario, igual que en el historial total
   */
  public record Meta(
      String symbol,
      String range,
      String currency,
      String valueKind,
      int points,
      MoneyPresentation presentation) {}
}
