package com.mx.cryptomonitor.user.application.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Códigos de verificación de correo en Redis (ADR-0057 D2.1). Se guarda solo el HMAC del código
 * ligado al usuario; uno vigente por usuario, TTL corto y tope de intentos: al agotarlo el código
 * se borra y hay que pedir otro.
 *
 * <p>Junto al código se emite un enlace de un solo uso (botón del correo) que vale lo mismo: usar
 * uno invalida el otro, y emitir de nuevo invalida ambos.
 *
 * <p>Claves: {@code auth:emailverify:{userId}} → hash {@code {h: hmac código, a: intentos, l: hmac
 * enlace}}, y {@code auth:emailverify:link:{hmac enlace}} → userId. Mismo TTL.
 */
@Service
public class EmailVerificationCodeStore {

  static final int MAX_ATTEMPTS = 5;
  private static final String KEY_PREFIX = "auth:emailverify:";
  private static final String HASH_FIELD = "h";
  private static final String ATTEMPTS_FIELD = "a";
  private static final String LINK_FIELD = "l";
  private static final String LINK_KEY_PREFIX = "auth:emailverify:link:";
  private static final int LINK_TOKEN_BYTES = 32;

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

  /** Lo que va en el correo; nunca se guarda en claro. */
  public record Issued(String code, String linkToken) {
    @Override
    public String toString() {
      return "Issued[REDACTED]";
    }
  }

  /** Emite código y enlace nuevos y reemplaza los anteriores. */
  public Issued issue(UUID userId) {
    String key = KEY_PREFIX + userId;
    deleteCurrent(key);
    String code = String.format("%06d", secureRandom.nextInt(1_000_000));
    byte[] bytes = new byte[LINK_TOKEN_BYTES];
    secureRandom.nextBytes(bytes);
    String linkToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String linkHash = linkHash(linkToken);
    redisTemplate
        .opsForHash()
        .putAll(
            key,
            Map.of(HASH_FIELD, hmac(userId, code), ATTEMPTS_FIELD, "0", LINK_FIELD, linkHash));
    redisTemplate.expire(key, ttl);
    redisTemplate.opsForValue().set(LINK_KEY_PREFIX + linkHash, userId.toString(), ttl);
    return new Issued(code, linkToken);
  }

  /**
   * Canjea el enlace: si es el vigente de su usuario, borra enlace y código y devuelve el usuario.
   * {@code GETDEL} es atómico: dos clics simultáneos no ganan ambos.
   */
  public Optional<UUID> consumeLink(String linkToken) {
    if (linkToken == null || linkToken.isBlank()) {
      return Optional.empty();
    }
    String linkHash = linkHash(linkToken.trim());
    String userId = redisTemplate.opsForValue().getAndDelete(LINK_KEY_PREFIX + linkHash);
    if (userId == null) {
      return Optional.empty();
    }
    String key = KEY_PREFIX + userId;
    Object current = redisTemplate.opsForHash().get(key, LINK_FIELD);
    if (current == null
        || !MessageDigest.isEqual(
            current.toString().getBytes(StandardCharsets.UTF_8),
            linkHash.getBytes(StandardCharsets.UTF_8))) {
      return Optional.empty();
    }
    redisTemplate.delete(key);
    return Optional.of(UUID.fromString(userId));
  }

  private void deleteCurrent(String key) {
    Object link = redisTemplate.opsForHash().get(key, LINK_FIELD);
    if (link != null) {
      redisTemplate.delete(LINK_KEY_PREFIX + link);
    }
    redisTemplate.delete(key);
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
      deleteCurrent(key);
      return false;
    }
    boolean matches =
        MessageDigest.isEqual(
            stored.toString().getBytes(StandardCharsets.UTF_8),
            hmac(userId, code.trim()).getBytes(StandardCharsets.UTF_8));
    if (matches || attempts == MAX_ATTEMPTS) {
      deleteCurrent(key);
    }
    return matches;
  }

  private String linkHash(String linkToken) {
    return hashService.hmacSha256("emailverify-link:" + linkToken);
  }

  private String hmac(UUID userId, String code) {
    return hashService.hmacSha256("emailverify:" + userId + ":" + code);
  }
}
