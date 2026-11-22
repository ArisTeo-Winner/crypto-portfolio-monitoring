package com.mx.cryptomonitor.asset.infrastructure.outbound.redis;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.asset.application.port.out.ListingSearchCachePort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort.ListingCandidate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Llave {@code catalog:listing-search:{TEXTO}} con la lista de listados en JSON (ADR-0041). */
@Component
@RequiredArgsConstructor
@Slf4j
public class ListingSearchCacheRedisAdapter implements ListingSearchCachePort {

  private static final String PREFIX = "catalog:listing-search:";
  private static final TypeReference<List<ListingCandidate>> LIST_TYPE = new TypeReference<>() {};

  private final StringRedisTemplate redisTemplate;
  private final ObjectMapper objectMapper;

  @Override
  public Optional<List<ListingCandidate>> find(String query) {
    try {
      String json = redisTemplate.opsForValue().get(key(query));
      return json == null ? Optional.empty() : Optional.of(objectMapper.readValue(json, LIST_TYPE));
    } catch (RuntimeException ex) {
      log.warn("Cache de busqueda de listados ilegible: {}", ex.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  @Override
  public void save(String query, List<ListingCandidate> listings, Duration ttl) {
    try {
      redisTemplate.opsForValue().set(key(query), objectMapper.writeValueAsString(listings), ttl);
    } catch (RuntimeException ex) {
      log.warn("No se guardo la busqueda de listados en cache: {}", ex.getClass().getSimpleName());
    }
  }

  private static String key(String query) {
    return PREFIX + query.toUpperCase(Locale.ROOT);
  }
}
