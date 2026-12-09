package com.mx.cryptomonitor.ratebook.infrastructure.outbound.cache;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.application.port.out.RatebookSharedCachePort;
import com.mx.cryptomonitor.ratebook.domain.model.PublishedSnapshot;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

/**
 * Caché del tarifario en Redis (ADR-0047 D7), con el prefijo propio {@code ratebook:*}. Las llaves
 * llevan solo ids y códigos; nunca tokens ni datos personales. Cualquier error de Redis se registra
 * y se trata como ausencia: los cálculos siguen contra PostgreSQL.
 */
@Slf4j
@Component
public class RedisRatebookCacheAdapter implements RatebookSharedCachePort {

  private static final String NONE = "NONE";

  private final StringRedisTemplate redis;
  private final ObjectMapper json;
  private final Duration pointerTtl;

  public RedisRatebookCacheAdapter(
      StringRedisTemplate redis,
      ObjectMapper json,
      @Value("${ratebook.cache.current-pointer-ttl:PT60S}") Duration pointerTtl) {
    this.redis = redis;
    this.json = json;
    this.pointerTtl = pointerTtl;
  }

  @Override
  public Optional<Optional<UUID>> currentPointer(RatebookKind kind, String scope) {
    try {
      String value = redis.opsForValue().get(pointerKey(kind, scope));
      if (value == null) {
        return Optional.empty();
      }
      return Optional.of(
          NONE.equals(value) ? Optional.empty() : Optional.of(UUID.fromString(value)));
    } catch (RuntimeException ex) {
      warn("leer el puntero", ex);
      return Optional.empty();
    }
  }

  @Override
  public void putCurrentPointer(RatebookKind kind, String scope, UUID publicationIdOrNull) {
    try {
      redis
          .opsForValue()
          .set(
              pointerKey(kind, scope),
              publicationIdOrNull == null ? NONE : publicationIdOrNull.toString(),
              pointerTtl);
    } catch (RuntimeException ex) {
      warn("guardar el puntero", ex);
    }
  }

  @Override
  public void evictCurrentPointer(RatebookKind kind, String scope) {
    try {
      redis.delete(pointerKey(kind, scope));
    } catch (RuntimeException ex) {
      warn("borrar el puntero", ex);
    }
  }

  @Override
  public Optional<PublishedSnapshot> snapshot(UUID publicationId) {
    try {
      String value = redis.opsForValue().get(snapshotKey(publicationId));
      return value == null
          ? Optional.empty()
          : Optional.of(json.readValue(value, PublishedSnapshot.class));
    } catch (Exception ex) {
      warn("leer una versión", ex);
      return Optional.empty();
    }
  }

  @Override
  public void putSnapshot(PublishedSnapshot snapshot) {
    try {
      // Sin vencimiento: una versión publicada no cambia nunca.
      redis
          .opsForValue()
          .set(snapshotKey(snapshot.publicationId()), json.writeValueAsString(snapshot));
    } catch (Exception ex) {
      warn("guardar una versión", ex);
    }
  }

  static String pointerKey(RatebookKind kind, String scope) {
    return "ratebook:current:" + kind.name() + ":" + scope;
  }

  static String snapshotKey(UUID publicationId) {
    return "ratebook:pub:" + publicationId;
  }

  private static void warn(String action, Exception ex) {
    log.warn(
        "Caché Redis del tarifario no disponible al {}: {}", action, ex.getClass().getSimpleName());
  }
}
