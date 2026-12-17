package com.mx.cryptomonitor.user.application.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Tokens de recuperación de contraseña en Redis (ADR-0055). Solo se guarda el HMAC del token, nunca
 * el token: quien lea Redis no puede canjearlo. Un solo uso (se borra al canjearse de forma
 * atómica).
 *
 * <p>Una solicitud anónima nunca invalida un enlace vigente: ni al emitir otro, ni al llegar al
 * tope. Conviven hasta {@value #MAX_ACTIVE_TOKENS} tokens por usuario; con el tope lleno no se
 * emite otro hasta que alguno venza o se canjee (el dueño ya tiene esos enlaces en su buzón, porque
 * todos se envían a su correo). Al canjear cualquiera se borran todos los demás.
 *
 * <p>Claves: {@code auth:pwreset:{hmac}} → userId, y {@code auth:pwreset:user-tokens:{userId}} →
 * conjunto ordenado de hmac vigentes (puntaje = momento de emisión). Ambas vencen con el TTL.
 */
@Service
public class PasswordResetTokenStore {

  static final int MAX_ACTIVE_TOKENS = 3;
  private static final String TOKEN_KEY_PREFIX = "auth:pwreset:";
  // Prefijo distinto del de la versión anterior (un String por usuario) para no chocar con
  // WRONGTYPE.
  private static final String USER_KEY_PREFIX = "auth:pwreset:user-tokens:";
  private static final int TOKEN_BYTES = 32;

  // KEYS[1] índice del usuario, KEYS[2] clave del token; ARGV: hash, userId, ahora, ttl ms, tope.
  // Las entradas viejas del índice pertenecen a tokens cuyo TTL ya venció.
  private static final RedisScript<Long> ISSUE_SCRIPT =
      new DefaultRedisScript<>(
          "redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, tonumber(ARGV[3]) - tonumber(ARGV[4])) "
              + "if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[5]) then return 0 end "
              + "redis.call('SET', KEYS[2], ARGV[2], 'PX', ARGV[4]) "
              + "redis.call('ZADD', KEYS[1], ARGV[3], ARGV[1]) "
              + "redis.call('PEXPIRE', KEYS[1], ARGV[4]) "
              + "return 1",
          Long.class);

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

  /**
   * Emite un token nuevo sin invalidar los vigentes, o nada si el usuario ya tiene {@value
   * #MAX_ACTIVE_TOKENS} vigentes.
   */
  public Optional<String> issue(UUID userId) {
    byte[] bytes = new byte[TOKEN_BYTES];
    secureRandom.nextBytes(bytes);
    String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String tokenHash = hashService.hmacSha256(rawToken);

    // Contar y emitir en un solo paso: las solicitudes corren en paralelo en el executor y un
    // check-then-act en Java dejaría que dos tareas vieran el mismo conteo y rebasaran el tope.
    Long issued =
        redisTemplate.execute(
            ISSUE_SCRIPT,
            List.of(USER_KEY_PREFIX + userId, TOKEN_KEY_PREFIX + tokenHash),
            tokenHash,
            userId.toString(),
            String.valueOf(System.currentTimeMillis()),
            String.valueOf(ttl.toMillis()),
            String.valueOf(MAX_ACTIVE_TOKENS));
    if (issued == null || issued == 0L) {
      return Optional.empty();
    }
    return Optional.of(rawToken);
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
}
