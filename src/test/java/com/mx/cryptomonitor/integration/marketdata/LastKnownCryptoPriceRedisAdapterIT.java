package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.mx.cryptomonitor.marketdata.domain.model.AssetType;
import com.mx.cryptomonitor.marketdata.domain.model.Money;
import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.ProviderId;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.redis.LastKnownCryptoPriceRedisAdapter;

/** Llave {@code marketdata:crypto:last:{SYM}} de ADR-0036 contra un Redis real. */
@Testcontainers(disabledWithoutDocker = true)
class LastKnownCryptoPriceRedisAdapterIT {

  @Container
  static final GenericContainer<?> redis =
      new GenericContainer<>(DockerImageName.parse("redis:7")).withExposedPorts(6379);

  private LettuceConnectionFactory connectionFactory;
  private StringRedisTemplate redisTemplate;

  @BeforeEach
  void setUp() {
    connectionFactory = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(6379));
    connectionFactory.afterPropertiesSet();
    redisTemplate = new StringRedisTemplate(connectionFactory);
    redisTemplate.afterPropertiesSet();
    redisTemplate.execute(
        (RedisCallback<Void>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  @AfterEach
  void tearDown() {
    connectionFactory.destroy();
  }

  @Test
  void savedQuoteIsReadBackWithItsOriginalTimeAndProvider() {
    LastKnownCryptoPriceRedisAdapter adapter = adapter(Duration.ofHours(24));
    PriceQuote quote =
        new PriceQuote(
            "HYPE",
            AssetType.CRYPTO,
            new Money(new BigDecimal("68.800000"), "USD"),
            Instant.now().truncatedTo(ChronoUnit.MILLIS),
            ProviderId.KRAKEN);

    adapter.save(quote);

    assertThat(adapter.find("HYPE")).contains(quote);
    assertThat(adapter.find("BNB")).isEmpty();
  }

  @Test
  void entryExpiresAfterMaxAge() {
    adapter(Duration.ofHours(24))
        .save(
            new PriceQuote(
                "BNB",
                AssetType.CRYPTO,
                new Money(new BigDecimal("585.13"), "USD"),
                Instant.now(),
                ProviderId.COINMARKETCAP));

    Long ttl = redisTemplate.getExpire("marketdata:crypto:last:BNB", TimeUnit.SECONDS);
    assertThat(ttl).isBetween(Duration.ofHours(24).minusMinutes(1).toSeconds(), 86_400L);
  }

  @Test
  void redisDownBehavesAsNoData() {
    LastKnownCryptoPriceRedisAdapter adapter = adapter(Duration.ofHours(24));
    connectionFactory.destroy();

    adapter.save(
        new PriceQuote(
            "BNB",
            AssetType.CRYPTO,
            new Money(BigDecimal.ONE, "USD"),
            Instant.now(),
            ProviderId.KRAKEN));
    assertThat(adapter.find("BNB")).isEmpty();
  }

  private LastKnownCryptoPriceRedisAdapter adapter(Duration maxAge) {
    return new LastKnownCryptoPriceRedisAdapter(redisTemplate, maxAge);
  }
}
