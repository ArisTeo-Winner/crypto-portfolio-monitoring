package com.mx.cryptomonitor.user.application.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Tokens de recuperación de contraseña en Redis (ADR-0055). Solo se guarda el HMAC del token, nunca
 * el token: quien lea Redis no puede canjearlo. Un solo uso (se borra al canjearse de forma
 * atómica).
 *
 * <p>Pedir un enlace nuevo <b>no</b> invalida los anteriores: la solicitud es anónima y, si lo
 * hiciera, cualquiera podría anular el enlace que el dueño acaba de recibir. Conviven hasta {@value
 * #MAX_ACTIVE_TOKENS} tokens por usuario (al pasar el tope se descarta el más viejo) y, al canjear
 * cualquiera, se borran todos los demás.
 *
 * <p>Claves: {@code auth:pwreset:{hmac}} → userId, y {@code auth:pwreset:user-tokens:{userId}} →
 * conjunto ordenado de hmac vigentes (puntaje = momento de emisión). Ambas vencen con el TTL.
 */
@Service
public class PasswordResetTokenStore {

  static final int MAX_ACTIVE_TOKENS = 3;
  private static final String TOKEN_KEY_PREFIX = "auth:pwreset:";
  // Prefijo distinto del de la versión anterior (un String por usuario) para no chocar con WRONGTYPE.
  private static final String USER_KEY_PREFIX = "auth:pwreset:user-tokens:";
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

  /** Emite un token nuevo para el usuario sin invalidar los que sigan vigentes. */
  public String issue(UUID userId) {
    byte[] bytes = new byte[TOKEN_BYTES];
    secureRandom.nextBytes(bytes);
    String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String tokenHash = hashService.hmacSha256(rawToken);
    String userKey = USER_KEY_PREFIX + userId;

    redisTemplate.opsForValue().set(TOKEN_KEY_PREFIX + tokenHash, userId.toString(), ttl);
    redisTemplate.opsForZSet().add(userKey, tokenHash, System.currentTimeMillis());
    redisTemplate.expire(userKey, ttl);
    dropOldestBeyondLimit(userKey);
    return rawToken;
  }

  /**
   * Canjea el token: si existe, lo borra y devuelve su usuario, y borra los demás tokens de ese
   * usuario. {@code GETDEL} es atómico, así que dos canjes simultáneos del mismo token no pueden
   * ganar ambos.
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
    Set<String> siblings = redisTemplate.opsForZSet().range(userKey, 0, -1);
    if (siblings != null) {
      siblings.forEach(hash -> redisTemplate.delete(TOKEN_KEY_PREFIX + hash));
    }
    redisTemplate.delete(userKey);
    return Optional.of(UUID.fromString(userId));
  }

  private void dropOldestBeyondLimit(String userKey) {
    Long size = redisTemplate.opsForZSet().size(userKey);
    if (size == null || size <= MAX_ACTIVE_TOKENS) {
      return;
    }
    Set<String> oldest = redisTemplate.opsForZSet().range(userKey, 0, size - MAX_ACTIVE_TOKENS - 1);
    if (oldest == null) {
      return;
    }
    for (String hash : oldest) {
      redisTemplate.delete(TOKEN_KEY_PREFIX + hash);
      redisTemplate.opsForZSet().remove(userKey, hash);
    }
  }
}
