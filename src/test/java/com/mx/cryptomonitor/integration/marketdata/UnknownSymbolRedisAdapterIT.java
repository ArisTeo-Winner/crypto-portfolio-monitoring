package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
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

import com.mx.cryptomonitor.marketdata.infrastructure.outbound.redis.UnknownSymbolRedisAdapter;

/** Llave {@code marketdata:quote:unknown:{SYM}} de ADR-0035 contra un Redis real. */
@Testcontainers(disabledWithoutDocker = true)
class UnknownSymbolRedisAdapterIT {

  @Container
  static final GenericContainer<?> redis =
      new GenericContainer<>(DockerImageName.parse("redis:7")).withExposedPorts(6379);

  private static final String KEY = "marketdata:quote:unknown:CETES91";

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
  void markedSymbolIsUnknownAndRecordsWhoSaidSo() {
    UnknownSymbolRedisAdapter adapter = adapter(Duration.ofHours(24));

    assertThat(adapter.isUnknown("CETES91")).isFalse();

    adapter.markUnknown("CETES91", "twelvedata");

    assertThat(adapter.isUnknown("CETES91")).isTrue();
    Map<Object, Object> fields = redisTemplate.opsForHash().entries(KEY);
    assertThat(fields).containsEntry("provider", "twelvedata").containsKey("recordedAt");
  }

  @Test
  void markExpiresAfterTheTtl() {
    UnknownSymbolRedisAdapter adapter = adapter(Duration.ofHours(24));

    adapter.markUnknown("CETES91", "twelvedata");

    Long ttlSeconds = redisTemplate.getExpire(KEY, TimeUnit.SECONDS);
    assertThat(ttlSeconds).isBetween(Duration.ofHours(24).minusMinutes(1).toSeconds(), 86_400L);
  }

  @Test
  void shortTtlLetsTheSymbolBeQueriedAgain() throws InterruptedException {
    UnknownSymbolRedisAdapter adapter = adapter(Duration.ofSeconds(1));

    adapter.markUnknown("CETES91", "twelvedata");
    Thread.sleep(1_500);

    assertThat(adapter.isUnknown("CETES91")).isFalse();
  }

  @Test
  void redisDownBehavesAsNotMarked() {
    UnknownSymbolRedisAdapter adapter = adapter(Duration.ofHours(24));
    connectionFactory.destroy();

    adapter.markUnknown("CETES91", "twelvedata");
    assertThat(adapter.isUnknown("CETES91")).isFalse();
  }

  @Test
  void marksStopAtTheCapAndTheCounterExpiresWithTheWindow() {
    UnknownSymbolRedisAdapter adapter =
        new UnknownSymbolRedisAdapter(redisTemplate, Clock.systemUTC(), Duration.ofHours(24), 2);

    adapter.markUnknown("AAA1", "twelvedata");
    adapter.markUnknown("AAA2", "twelvedata");
    adapter.markUnknown("AAA3", "twelvedata");

    assertThat(adapter.isUnknown("AAA1")).isTrue();
    assertThat(adapter.isUnknown("AAA2")).isTrue();
    assertThat(adapter.isUnknown("AAA3")).as("pasado el tope no se crean llaves").isFalse();
    assertThat(redisTemplate.getExpire("marketdata:quote:unknown-count", TimeUnit.SECONDS))
        .isBetween(Duration.ofHours(24).minusMinutes(1).toSeconds(), 86_400L);
  }

  private UnknownSymbolRedisAdapter adapter(Duration ttl) {
    return new UnknownSymbolRedisAdapter(redisTemplate, Clock.systemUTC(), ttl, 1000);
  }
}
