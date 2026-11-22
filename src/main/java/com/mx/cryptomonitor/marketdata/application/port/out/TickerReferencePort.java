package com.mx.cryptomonitor.marketdata.application.port.out;

import java.time.LocalDate;

/**
 * Referencia de tickers de un proveedor (ADR-0040 F1): dice si un ticker cotiza hoy, si fue dado de
 * baja (y cuándo) o si el proveedor no lo conoce. Solo identidad y estado; no trae precios.
 *
 * <p>Una falla del proveedor (límite, error de red) se propaga como excepción: el llamador la trata
 * como "sin respuesta, reintentar después", nunca como "dado de baja".
 */
public interface TickerReferencePort {

  ListingLookup lookup(String symbol);

  enum ListingState {
    /** Hay un listado vigente con ese ticker. */
    ACTIVE,
    /** No hay listado vigente y sí uno inactivo: el ticker fue dado de baja. */
    DELISTED,
    /** El proveedor no conoce el ticker (p. ej. un listado fuera de su mercado). */
    NOT_FOUND
  }

  /**
   * @param delistedOn fecha de baja si {@code state == DELISTED} y el proveedor la reporta
   */
  record ListingLookup(ListingState state, LocalDate delistedOn) {

    public static ListingLookup active() {
      return new ListingLookup(ListingState.ACTIVE, null);
    }

    public static ListingLookup delisted(LocalDate delistedOn) {
      return new ListingLookup(ListingState.DELISTED, delistedOn);
    }

    public static ListingLookup notFound() {
      return new ListingLookup(ListingState.NOT_FOUND, null);
    }
  }
}
