package com.mx.cryptomonitor.marketdata.infrastructure.outbound.redis;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.UnknownSymbolPort;

import lombok.extern.slf4j.Slf4j;

/**
 * {@code marketdata:quote:unknown:{SYM}} con TTL {@code ttl} (ADR-0035). Vence sola: un símbolo mal
 * marcado vuelve a consultarse al día siguiente, o antes si se borra la llave.
 */
@Component
@ConditionalOnProperty(
    name = "marketdata.quote.unknown-symbol.enabled",
    havingValue = "true",
    matchIfMissing = true)
@Slf4j
public class UnknownSymbolRedisAdapter implements UnknownSymbolPort {

  static final String PREFIX = "marketdata:quote:unknown:";

  private final StringRedisTemplate redisTemplate;
  private final Clock clock;
  private final Duration ttl;

  public UnknownSymbolRedisAdapter(
      StringRedisTemplate redisTemplate,
      Clock clock,
      @Value("${marketdata.quote.unknown-symbol.ttl:PT24H}") Duration ttl) {
    this.redisTemplate = redisTemplate;
    this.clock = clock;
    this.ttl = ttl;
  }

  @Override
  public boolean isUnknown(String symbol) {
    try {
      return Boolean.TRUE.equals(redisTemplate.hasKey(PREFIX + symbol));
    } catch (RuntimeException ex) {
      log.warn("No se pudo leer la marca de simbolo desconocido de {}: {}", symbol, ex.toString());
      return false;
    }
  }

  @Override
  public void markUnknown(String symbol, String providerName) {
    try {
      String key = PREFIX + symbol;
      redisTemplate
          .opsForHash()
          .putAll(
              key,
              Map.of(
                  "provider",
                  providerName == null ? "" : providerName,
                  "recordedAt",
                  clock.instant().toString()));
      redisTemplate.expire(key, ttl);
    } catch (RuntimeException ex) {
      log.warn("No se pudo marcar {} como simbolo desconocido: {}", symbol, ex.toString());
    }
  }
}
