package com.mx.cryptomonitor.asset.application.port.out;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort.ListingCandidate;

/**
 * Resultados de búsqueda de listados ya consultados, por texto buscado (ADR-0041). Mientras el
 * usuario escribe, cada prefijo es una consulta; la caché evita repetirlas contra el proveedor.
 */
public interface ListingSearchCachePort {

  Optional<List<ListingCandidate>> find(String query);

  void save(String query, List<ListingCandidate> listings, Duration ttl);
}
