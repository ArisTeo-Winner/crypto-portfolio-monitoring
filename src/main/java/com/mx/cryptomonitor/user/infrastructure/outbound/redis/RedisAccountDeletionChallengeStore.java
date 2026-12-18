package com.mx.cryptomonitor.user.infrastructure.outbound.redis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore;
import com.mx.cryptomonitor.user.application.service.RefreshTokenHashService;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionResendNotAllowedException;

/**
 * Reto de eliminación en Redis (ADR-0058 D3), con el mismo esquema que la verificación de correo.
 *
 * <p>Claves: {@code auth:acctdel:code:{userId}} → hash {@code {h: hmac código, a: intentos, l: hmac
 * enlace, loc, r: reenvíos usados, n: próximo reenvío, x: vence}} y {@code auth:acctdel:link:{hmac
 * enlace}} → userId. Mismo TTL.
 */
@Component
public class RedisAccountDeletionChallengeStore implements AccountDeletionChallengeStore {

  private static final String KEY_PREFIX = "auth:acctdel:code:";
  private static final String LINK_KEY_PREFIX = "auth:acctdel:link:";
  private static final String HASH_FIELD = "h";
  private static final String ATTEMPTS_FIELD = "a";
  private static final String LINK_FIELD = "l";
  private static final String LOCALE_FIELD = "loc";
  private static final String RESENDS_FIELD = "r";
  private static final String NEXT_RESEND_FIELD = "n";
  private static final String EXPIRES_FIELD = "x";
  private static final int LINK_TOKEN_BYTES = 32;
  private static final long FIRST_RESEND_WAIT_SECONDS = 60;

  private final StringRedisTemplate redisTemplate;
  private final RefreshTokenHashService hashService;
  private final Duration ttl;
  private final SecureRandom secureRandom = new SecureRandom();

  public RedisAccountDeletionChallengeStore(
      StringRedisTemplate redisTemplate,
      RefreshTokenHashService hashService,
      @Value("${account.deletion.challenge-ttl-minutes:15}") long ttlMinutes) {
    this.redisTemplate = redisTemplate;
    this.hashService = hashService;
    this.ttl = Duration.ofMinutes(ttlMinutes);
  }

  @Override
  public Duration ttl() {
    return ttl;
  }

  @Override
  public Issued issue(UUID userId, String locale, Instant now) {
    return write(userId, locale, 0, now);
  }

  @Override
  public Optional<Issued> reissue(UUID userId, Instant now) {
    Optional<Challenge> current = find(userId, now);
    if (current.isEmpty()) {
      return Optional.empty();
    }
    Challenge challenge = current.get();
    if (challenge.resendsRemaining() <= 0) {
      throw new AccountDeletionResendNotAllowedException(
          Duration.between(now, challenge.expiresAt()).toSeconds());
    }
    if (now.isBefore(challenge.resendAvailableAt())) {
      throw new AccountDeletionResendNotAllowedException(
          Duration.between(now, challenge.resendAvailableAt()).toSeconds() + 1);
    }
    int used = MAX_RESENDS - challenge.resendsRemaining() + 1;
    return Optional.of(write(userId, challenge.locale(), used, now));
  }

  @Override
  public Optional<Challenge> find(UUID userId, Instant now) {
    List<Object> values =
        redisTemplate
            .opsForHash()
            .multiGet(
                KEY_PREFIX + userId,
                List.of(LOCALE_FIELD, EXPIRES_FIELD, NEXT_RESEND_FIELD, RESENDS_FIELD));
    if (values == null || values.stream().anyMatch(v -> v == null)) {
      return Optional.empty();
    }
    Instant expiresAt = Instant.ofEpochMilli(Long.parseLong(values.get(1).toString()));
    if (!now.isBefore(expiresAt)) {
      return Optional.empty();
    }
    int used = Integer.parseInt(values.get(3).toString());
    return Optional.of(
        new Challenge(
            values.get(0).toString(),
            expiresAt,
            Instant.ofEpochMilli(Long.parseLong(values.get(2).toString())),
            Math.max(0, MAX_RESENDS - used)));
  }

  @Override
  public CodeCheck verifyCode(UUID userId, String code) {
    String key = KEY_PREFIX + userId;
    List<Object> values =
        redisTemplate.opsForHash().multiGet(key, List.of(HASH_FIELD, LOCALE_FIELD));
    if (values == null || values.get(0) == null || code == null) {
      return CodeCheck.noChallenge();
    }
    String locale = values.get(1) == null ? null : values.get(1).toString();
    Long attempts = redisTemplate.opsForHash().increment(key, ATTEMPTS_FIELD, 1);
    if (attempts == null || attempts > MAX_ATTEMPTS) {
      deleteCurrent(key);
      return new CodeCheck(true, false, 0, locale);
    }
    boolean matches =
        MessageDigest.isEqual(
            values.get(0).toString().getBytes(StandardCharsets.UTF_8),
            codeHash(userId, code.trim()).getBytes(StandardCharsets.UTF_8));
    if (matches || attempts == MAX_ATTEMPTS) {
      deleteCurrent(key);
    }
    return new CodeCheck(true, matches, (int) (MAX_ATTEMPTS - attempts), locale);
  }

  @Override
  public Optional<Redeemed> consumeLink(String linkToken) {
    if (linkToken == null || linkToken.isBlank()) {
      return Optional.empty();
    }
    String linkHash = linkHash(linkToken.trim());
    String userId = redisTemplate.opsForValue().getAndDelete(LINK_KEY_PREFIX + linkHash);
    if (userId == null) {
      return Optional.empty();
    }
    String key = KEY_PREFIX + userId;
    List<Object> values =
        redisTemplate.opsForHash().multiGet(key, List.of(LINK_FIELD, LOCALE_FIELD));
    if (values == null
        || values.get(0) == null
        || !MessageDigest.isEqual(
            values.get(0).toString().getBytes(StandardCharsets.UTF_8),
            linkHash.getBytes(StandardCharsets.UTF_8))) {
      return Optional.empty();
    }
    redisTemplate.delete(key);
    return Optional.of(
        new Redeemed(
            UUID.fromString(userId), values.get(1) == null ? null : values.get(1).toString()));
  }

  private Issued write(UUID userId, String locale, int resendsUsed, Instant now) {
    String key = KEY_PREFIX + userId;
    deleteCurrent(key);
    String code = String.format("%06d", secureRandom.nextInt(1_000_000));
    byte[] bytes = new byte[LINK_TOKEN_BYTES];
    secureRandom.nextBytes(bytes);
    String linkToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String linkHash = linkHash(linkToken);
    Instant expiresAt = now.plus(ttl);
    // La espera crece en cada reenvío: 60 s, 120 s, 240 s.
    Instant resendAvailableAt = now.plusSeconds(FIRST_RESEND_WAIT_SECONDS << resendsUsed);

    Map<String, String> fields = new HashMap<>();
    fields.put(HASH_FIELD, codeHash(userId, code));
    fields.put(ATTEMPTS_FIELD, "0");
    fields.put(LINK_FIELD, linkHash);
    fields.put(LOCALE_FIELD, locale);
    fields.put(RESENDS_FIELD, Integer.toString(resendsUsed));
    fields.put(NEXT_RESEND_FIELD, Long.toString(resendAvailableAt.toEpochMilli()));
    fields.put(EXPIRES_FIELD, Long.toString(expiresAt.toEpochMilli()));
    redisTemplate.opsForHash().putAll(key, fields);
    redisTemplate.expire(key, ttl);
    redisTemplate.opsForValue().set(LINK_KEY_PREFIX + linkHash, userId.toString(), ttl);
    return new Issued(
        code,
        linkToken,
        new Challenge(locale, expiresAt, resendAvailableAt, MAX_RESENDS - resendsUsed));
  }

  private void deleteCurrent(String key) {
    Object link = redisTemplate.opsForHash().get(key, LINK_FIELD);
    if (link != null) {
      redisTemplate.delete(LINK_KEY_PREFIX + link);
    }
    redisTemplate.delete(key);
  }

  private String linkHash(String linkToken) {
    return hashService.hmacSha256("acctdel-link:" + linkToken);
  }

  private String codeHash(UUID userId, String code) {
    return hashService.hmacSha256("acctdel:" + userId + ":" + code);
  }
}
