package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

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

import com.mx.cryptomonitor.marketdata.infrastructure.outbound.redis.DelistedSymbolRedisAdapter;

/** Llaves de bajas en bolsa de ADR-0040 F1 contra un Redis real. */
@Testcontainers(disabledWithoutDocker = true)
class DelistedSymbolRedisAdapterIT {

  @Container
  static final GenericContainer<?> redis =
      new GenericContainer<>(DockerImageName.parse("redis:7")).withExposedPorts(6379);

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-20T19:00:00Z"), ZoneOffset.UTC);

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
  void delistedSymbolIsRememberedWithItsDateAndExpires() {
    DelistedSymbolRedisAdapter adapter = adapter(200);

    assertThat(adapter.isDelisted("SYNT")).isFalse();
    adapter.markDelisted("SYNT", LocalDate.of(2018, 10, 10));

    assertThat(adapter.isDelisted("SYNT")).isTrue();
    assertThat(redisTemplate.opsForHash().get("marketdata:quote:delisted:SYNT", "delistedOn"))
        .isEqualTo("2018-10-10");
    Long ttl = redisTemplate.getExpire("marketdata:quote:delisted:SYNT");
    assertThat(ttl).isPositive().isLessThanOrEqualTo(Duration.ofDays(30).toSeconds());
  }

  @Test
  void delistingWithoutKnownDateIsStillRemembered() {
    DelistedSymbolRedisAdapter adapter = adapter(200);

    adapter.markDelisted("OLD", null);

    assertThat(adapter.isDelisted("OLD")).isTrue();
  }

  @Test
  void aSymbolIsCheckedOnlyOncePerIntervalUntilReleased() {
    DelistedSymbolRedisAdapter adapter = adapter(200);

    assertThat(adapter.claimCheck("SYNT")).isTrue();
    assertThat(adapter.claimCheck("SYNT")).isFalse();
    Long ttl = redisTemplate.getExpire("marketdata:listing:checked:SYNT");
    assertThat(ttl).isPositive().isLessThanOrEqualTo(Duration.ofDays(7).toSeconds());

    adapter.releaseCheck("SYNT");

    assertThat(adapter.claimCheck("SYNT")).isTrue();
  }

  @Test
  void dailyCapStopsNewChecksAndDoesNotLeaveReservationsBehind() {
    DelistedSymbolRedisAdapter adapter = adapter(2);

    assertThat(adapter.claimCheck("AAA")).isTrue();
    assertThat(adapter.claimCheck("BBB")).isTrue();
    assertThat(adapter.claimCheck("CCC")).isFalse();

    assertThat(redisTemplate.hasKey("marketdata:listing:checked:CCC")).isFalse();
    assertThat(redisTemplate.getExpire("marketdata:listing:check-count")).isPositive();
  }

  private DelistedSymbolRedisAdapter adapter(long maxChecksPerDay) {
    return new DelistedSymbolRedisAdapter(
        redisTemplate, CLOCK, Duration.ofDays(30), Duration.ofDays(7), maxChecksPerDay);
  }
}
