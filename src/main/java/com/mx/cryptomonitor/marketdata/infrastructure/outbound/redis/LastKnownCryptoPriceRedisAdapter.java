package com.mx.cryptomonitor.marketdata.infrastructure.outbound.redis;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownCryptoPricePort;
import com.mx.cryptomonitor.marketdata.domain.model.AssetType;
import com.mx.cryptomonitor.marketdata.domain.model.Money;
import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.ProviderId;

import lombok.extern.slf4j.Slf4j;

/**
 * {@code marketdata:crypto:last:{SYM}} con TTL {@code max-age} (ADR-0036). Solo se escribe con un
 * precio que un proveedor entregó, así que las llaves corresponden a símbolos reales. Cualquier
 * fallo de Redis se registra y se trata como "no hay dato".
 */
@Component
@ConditionalOnProperty(
    name = "marketdata.crypto-spot.last-known.enabled",
    havingValue = "true",
    matchIfMissing = true)
@Slf4j
public class LastKnownCryptoPriceRedisAdapter implements LastKnownCryptoPricePort {

  static final String PREFIX = "marketdata:crypto:last:";

  private static final String PRICE = "price";
  private static final String CURRENCY = "currency";
  private static final String AS_OF = "asOf";
  private static final String PROVIDER = "provider";

  private final StringRedisTemplate redisTemplate;
  private final Duration maxAge;

  public LastKnownCryptoPriceRedisAdapter(
      StringRedisTemplate redisTemplate,
      @Value("${marketdata.crypto-spot.last-known.max-age:PT24H}") Duration maxAge) {
    this.redisTemplate = redisTemplate;
    this.maxAge = maxAge;
  }

  @Override
  public Optional<PriceQuote> find(String symbol) {
    try {
      Map<Object, Object> fields = redisTemplate.opsForHash().entries(PREFIX + symbol);
      if (fields.isEmpty()) {
        return Optional.empty();
      }
      return Optional.of(
          new PriceQuote(
              symbol,
              AssetType.CRYPTO,
              new Money(new BigDecimal((String) fields.get(PRICE)), (String) fields.get(CURRENCY)),
              Instant.parse((String) fields.get(AS_OF)),
              ProviderId.valueOf((String) fields.get(PROVIDER))));
    } catch (RuntimeException ex) {
      log.warn("No se pudo leer el ultimo precio conocido de {}: {}", symbol, ex.toString());
      return Optional.empty();
    }
  }

  @Override
  public void save(PriceQuote quote) {
    try {
      String key = PREFIX + quote.symbol();
      redisTemplate
          .opsForHash()
          .putAll(
              key,
              Map.of(
                  PRICE, quote.price().amount().toPlainString(),
                  CURRENCY, quote.price().currency(),
                  AS_OF, quote.asOf().toString(),
                  PROVIDER, quote.provider().name()));
      redisTemplate.expire(key, maxAge);
    } catch (RuntimeException ex) {
      log.warn(
          "No se pudo guardar el ultimo precio conocido de {}: {}", quote.symbol(), ex.toString());
    }
  }
}
