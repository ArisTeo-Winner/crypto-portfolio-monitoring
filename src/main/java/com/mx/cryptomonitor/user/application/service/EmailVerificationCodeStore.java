package com.mx.cryptomonitor.user.application.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Códigos de verificación de correo en Redis (ADR-0057 D2.1). Se guarda solo el HMAC del código
 * ligado al usuario; uno vigente por usuario, TTL corto y tope de intentos: al agotarlo el código
 * se borra y hay que pedir otro.
 *
 * <p>Clave: {@code auth:emailverify:{userId}} → hash {@code {h: hmac, a: intentos}}.
 */
@Service
public class EmailVerificationCodeStore {

  static final int MAX_ATTEMPTS = 5;
  private static final String KEY_PREFIX = "auth:emailverify:";
  private static final String HASH_FIELD = "h";
  private static final String ATTEMPTS_FIELD = "a";

  private final StringRedisTemplate redisTemplate;
  private final RefreshTokenHashService hashService;
  private final Duration ttl;
  private final SecureRandom secureRandom = new SecureRandom();

  public EmailVerificationCodeStore(
      StringRedisTemplate redisTemplate,
      RefreshTokenHashService hashService,
      @Value("${email-verification.code-ttl-minutes:15}") long ttlMinutes) {
    this.redisTemplate = redisTemplate;
    this.hashService = hashService;
    this.ttl = Duration.ofMinutes(ttlMinutes);
  }

  public Duration ttl() {
    return ttl;
  }

  /** Emite un código nuevo y reemplaza el anterior. */
  public String issue(UUID userId) {
    String code = String.format("%06d", secureRandom.nextInt(1_000_000));
    String key = KEY_PREFIX + userId;
    redisTemplate.delete(key);
    redisTemplate
        .opsForHash()
        .putAll(key, Map.of(HASH_FIELD, hmac(userId, code), ATTEMPTS_FIELD, "0"));
    redisTemplate.expire(key, ttl);
    return code;
  }

  /** {@code true} y borra el código si coincide; cada intento fallido cuenta. */
  public boolean verify(UUID userId, String code) {
    String key = KEY_PREFIX + userId;
    Object stored = redisTemplate.opsForHash().get(key, HASH_FIELD);
    if (stored == null || code == null) {
      return false;
    }
    Long attempts = redisTemplate.opsForHash().increment(key, ATTEMPTS_FIELD, 1);
    if (attempts == null || attempts > MAX_ATTEMPTS) {
      redisTemplate.delete(key);
      return false;
    }
    boolean matches =
        MessageDigest.isEqual(
            stored.toString().getBytes(StandardCharsets.UTF_8),
            hmac(userId, code.trim()).getBytes(StandardCharsets.UTF_8));
    if (matches || attempts == MAX_ATTEMPTS) {
      redisTemplate.delete(key);
    }
    return matches;
  }

  private String hmac(UUID userId, String code) {
    return hashService.hmacSha256("emailverify:" + userId + ":" + code);
  }
}
