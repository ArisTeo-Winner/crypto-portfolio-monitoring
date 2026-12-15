package com.mx.cryptomonitor.user.application.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Tokens de recuperación de contraseña en Redis (ADR-0055). Solo se guarda el HMAC del token, nunca
 * el token: quien lea Redis no puede canjearlo. Un solo uso (se borra al canjearse de forma
 * atómica) y un solo token vigente por usuario (emitir uno nuevo invalida el anterior).
 *
 * <p>Claves: {@code auth:pwreset:{hmac}} → userId, y {@code auth:pwreset:user:{userId}} → hmac
 * vigente. Ambas vencen con el TTL del token.
 */
@Service
public class PasswordResetTokenStore {

  private static final String TOKEN_KEY_PREFIX = "auth:pwreset:";
  private static final String USER_KEY_PREFIX = "auth:pwreset:user:";
  private static final int TOKEN_BYTES = 32;

  private final StringRedisTemplate redisTemplate;
  private final RefreshTokenHashService hashService;
  private final Duration ttl;
  private final SecureRandom secureRandom = new SecureRandom();

  public PasswordResetTokenStore(
      StringRedisTemplate redisTemplate,
      RefreshTokenHashService hashService,
      @Value("${password-reset.token-ttl-minutes:30}") long ttlMinutes) {
    this.redisTemplate = redisTemplate;
    this.hashService = hashService;
    this.ttl = Duration.ofMinutes(ttlMinutes);
  }

  public Duration ttl() {
    return ttl;
  }

  /** Emite un token nuevo para el usuario e invalida el anterior, si había. */
  public String issue(UUID userId) {
    String userKey = USER_KEY_PREFIX + userId;
    String previousHash = redisTemplate.opsForValue().get(userKey);
    if (previousHash != null) {
      redisTemplate.delete(TOKEN_KEY_PREFIX + previousHash);
    }

    byte[] bytes = new byte[TOKEN_BYTES];
    secureRandom.nextBytes(bytes);
    String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String tokenHash = hashService.hmacSha256(rawToken);

    redisTemplate.opsForValue().set(TOKEN_KEY_PREFIX + tokenHash, userId.toString(), ttl);
    redisTemplate.opsForValue().set(userKey, tokenHash, ttl);
    return rawToken;
  }

  /**
   * Canjea el token: si existe, lo borra y devuelve su usuario. {@code GETDEL} es atómico, así que
   * dos canjes simultáneos del mismo token no pueden ganar ambos.
   */
  public Optional<UUID> consume(String rawToken) {
    if (rawToken == null || rawToken.isBlank()) {
      return Optional.empty();
    }
    String tokenHash = hashService.hmacSha256(rawToken.trim());
    String userId = redisTemplate.opsForValue().getAndDelete(TOKEN_KEY_PREFIX + tokenHash);
    if (userId == null) {
      return Optional.empty();
    }
    String userKey = USER_KEY_PREFIX + userId;
    if (tokenHash.equals(redisTemplate.opsForValue().get(userKey))) {
      redisTemplate.delete(userKey);
    }
    return Optional.of(UUID.fromString(userId));
  }
}
