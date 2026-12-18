package com.mx.cryptomonitor.user.infrastructure.outbound.redis;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.user.application.port.out.ErasureJobLock;

import lombok.RequiredArgsConstructor;

/** {@code SET NX PX} con dueño; liberar compara el dueño en Lua para no soltar uno ajeno. */
@Component
@RequiredArgsConstructor
public class RedisErasureJobLock implements ErasureJobLock {

  static final String KEY = "lock:account-erasure-job";

  private static final DefaultRedisScript<Long> RELEASE =
      new DefaultRedisScript<>(
          "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1])"
              + " else return 0 end",
          Long.class);

  private final StringRedisTemplate redis;

  @Override
  public Optional<String> tryAcquire(Duration ttl) {
    String owner = UUID.randomUUID().toString();
    Boolean acquired = redis.opsForValue().setIfAbsent(KEY, owner, ttl);
    return Boolean.TRUE.equals(acquired) ? Optional.of(owner) : Optional.empty();
  }

  @Override
  public void release(String owner) {
    redis.execute(RELEASE, List.of(KEY), owner);
  }
}
