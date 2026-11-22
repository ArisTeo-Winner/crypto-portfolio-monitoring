package com.mx.cryptomonitor.asset.application.port.out;

import java.util.List;
import java.util.Optional;

/**
 * Búsqueda de listados por ticker o nombre en todas las bolsas (ADR-0041): "BIMB" devuelve BIMBOA
 * de la BMV en pesos y BMBOY de OTC en dólares. Cada listado trae su bolsa y su moneda, que son las
 * que deciden cómo se cotiza y en qué moneda se registra la operación.
 */
public interface ListingSearchPort {

  /**
   * @return vacío si el proveedor falló (no se guarda en caché); una lista, aunque esté vacía, si
   *     respondió
   */
  Optional<List<ListingCandidate>> search(String query);

  /**
   * @param exchange nombre corto de la bolsa como lo muestra el proveedor ({@code BMV}, {@code
   *     OTC})
   * @param mic código ISO 10383 de la bolsa ({@code XMEX}, {@code PINX})
   * @param currency moneda en que cotiza el listado ({@code MXN}, {@code GBX})
   * @param instrumentType tipo según el proveedor ({@code Common Stock}, {@code ETF})
   */
  record ListingCandidate(
      String symbol,
      String name,
      String exchange,
      String mic,
      String currency,
      String instrumentType) {}
}
