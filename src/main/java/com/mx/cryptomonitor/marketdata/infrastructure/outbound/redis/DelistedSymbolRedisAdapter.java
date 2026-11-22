package com.mx.cryptomonitor.marketdata.infrastructure.outbound.redis;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.DelistedSymbolPort;

import lombok.extern.slf4j.Slf4j;

/**
 * Llaves de ADR-0040 F1:
 *
 * <ul>
 *   <li>{@code marketdata:quote:delisted:{SYM}}: símbolo dado de baja, con TTL {@code ttl}. Al
 *       vencer, el siguiente fallo de cotización lo vuelve a verificar: si el ticker se reutilizó o
 *       volvió a cotizar, se recupera solo.
 *   <li>{@code marketdata:listing:checked:{SYM}}: verificación reciente, con TTL {@code
 *       check-interval}; evita preguntar por el mismo símbolo en cada ciclo de precios.
 *   <li>{@code marketdata:listing:check-count}: tope de verificaciones por día ({@code
 *       max-checks-per-day}); el endpoint de cotización es público.
 * </ul>
 */
@Component
@ConditionalOnProperty(
    name = "marketdata.quote.delisting.enabled",
    havingValue = "true",
    matchIfMissing = true)
@Slf4j
public class DelistedSymbolRedisAdapter implements DelistedSymbolPort {

  static final String DELISTED_PREFIX = "marketdata:quote:delisted:";
  static final String CHECKED_PREFIX = "marketdata:listing:checked:";
  static final String CHECK_COUNTER = "marketdata:listing:check-count";
  private static final Duration COUNTER_WINDOW = Duration.ofDays(1);

  private final StringRedisTemplate redisTemplate;
  private final Clock clock;
  private final Duration ttl;
  private final Duration checkInterval;
  private final long maxChecksPerDay;

  public DelistedSymbolRedisAdapter(
      StringRedisTemplate redisTemplate,
      Clock clock,
      @Value("${marketdata.quote.delisting.ttl:P30D}") Duration ttl,
      @Value("${marketdata.quote.delisting.check-interval:P7D}") Duration checkInterval,
      @Value("${marketdata.quote.delisting.max-checks-per-day:200}") long maxChecksPerDay) {
    this.redisTemplate = redisTemplate;
    this.clock = clock;
    this.ttl = ttl;
    this.checkInterval = checkInterval;
    this.maxChecksPerDay = maxChecksPerDay;
  }

  @Override
  public boolean isDelisted(String symbol) {
    try {
      return Boolean.TRUE.equals(redisTemplate.hasKey(DELISTED_PREFIX + symbol));
    } catch (RuntimeException ex) {
      log.warn("No se pudo leer la marca de baja de {}: {}", symbol, ex.toString());
      return false;
    }
  }

  @Override
  public void markDelisted(String symbol, LocalDate delistedOn) {
    try {
      String key = DELISTED_PREFIX + symbol;
      redisTemplate
          .opsForHash()
          .putAll(
              key,
              Map.of(
                  "delistedOn",
                  delistedOn == null ? "" : delistedOn.toString(),
                  "recordedAt",
                  clock.instant().toString()));
      redisTemplate.expire(key, ttl);
    } catch (RuntimeException ex) {
      log.warn("No se pudo marcar {} como dado de baja: {}", symbol, ex.toString());
    }
  }

  @Override
  public boolean claimCheck(String symbol) {
    try {
      Boolean claimed =
          redisTemplate
              .opsForValue()
              .setIfAbsent(CHECKED_PREFIX + symbol, clock.instant().toString(), checkInterval);
      if (!Boolean.TRUE.equals(claimed)) {
        return false;
      }
      if (!withinDailyCap()) {
        redisTemplate.delete(CHECKED_PREFIX + symbol);
        return false;
      }
      return true;
    } catch (RuntimeException ex) {
      log.warn("No se pudo reservar la verificacion de {}: {}", symbol, ex.toString());
      return false;
    }
  }

  @Override
  public void releaseCheck(String symbol) {
    try {
      redisTemplate.delete(CHECKED_PREFIX + symbol);
    } catch (RuntimeException ex) {
      log.warn("No se pudo liberar la verificacion de {}: {}", symbol, ex.toString());
    }
  }

  private boolean withinDailyCap() {
    Long checks = redisTemplate.opsForValue().increment(CHECK_COUNTER);
    // Si el EXPIRE no se aplico (un corte justo despues del INCR), el contador no venceria.
    Long expire = redisTemplate.getExpire(CHECK_COUNTER);
    if (checks != null && checks == 1L || expire != null && expire < 0) {
      redisTemplate.expire(CHECK_COUNTER, COUNTER_WINDOW);
    }
    if (checks != null && checks > maxChecksPerDay) {
      if (checks == maxChecksPerDay + 1) {
        log.warn(
            "Tope de {} verificaciones de baja por dia alcanzado: no se verifican mas hasta que"
                + " venza el contador.",
            maxChecksPerDay);
      }
      return false;
    }
    return true;
  }
}
