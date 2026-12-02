package com.mx.cryptomonitor.ratebook.application.port.out;

import java.util.Optional;
import java.util.UUID;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.domain.model.PublishedSnapshot;

/**
 * Caché compartida entre instancias (Redis, ADR-0047 D7). Nunca es la fuente: toda falla se trata
 * como "no está" y se lee de PostgreSQL.
 */
public interface RatebookSharedCachePort {

  /** Puntero a la versión vigente; {@code Optional.of(Optional.empty())} = se sabe que no hay. */
  Optional<Optional<UUID>> currentPointer(RatebookKind kind, String scope);

  void putCurrentPointer(RatebookKind kind, String scope, UUID publicationIdOrNull);

  void evictCurrentPointer(RatebookKind kind, String scope);

  Optional<PublishedSnapshot> snapshot(UUID publicationId);

  void putSnapshot(PublishedSnapshot snapshot);
}
