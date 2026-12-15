package com.mx.cryptomonitor.user.infrastructure.inbound.rest.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.AbstractRequestRateLimiter;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.HttpRequestClientKeyResolver;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.RateLimitStore;
import com.mx.cryptomonitor.user.domain.exception.TooManyPasswordResetRequestsException;

/**
 * Límite de solicitudes de recuperación por correo destino (ADR-0055), además del límite por IP:
 * evita que alguien llene de correos el buzón de otra persona rotando de IP. La llave es el SHA-256
 * del correo normalizado; el correo nunca queda en claro en el almacén de límites.
 */
@Component
public class PasswordResetEmailRateLimiter extends AbstractRequestRateLimiter {

  private static final String NAMESPACE = "password-reset-email";

  @Autowired
  public PasswordResetEmailRateLimiter(
      RateLimitStore rateLimitStore,
      HttpRequestClientKeyResolver clientKeyResolver,
      @Value("${security.password-reset-email-rate-limit.enabled:true}") boolean enabled,
      @Value("${security.password-reset-email-rate-limit.max-attempts:3}") int maxAttempts,
      @Value("${security.password-reset-email-rate-limit.window-seconds:3600}")
          long windowSeconds) {
    super(NAMESPACE, enabled, maxAttempts, windowSeconds, null, rateLimitStore, clientKeyResolver);
    validateConfig(maxAttempts, windowSeconds);
  }

  public PasswordResetEmailRateLimiter(
      boolean enabled, int maxAttempts, long windowSeconds, LongSupplier clockMillis) {
    super(
        NAMESPACE,
        enabled,
        maxAttempts,
        windowSeconds,
        null,
        inMemoryStore(clockMillis),
        localClientKeyResolver());
    validateConfig(maxAttempts, windowSeconds);
  }

  public void validateEmailOrThrow(String email) {
    validateKeyOrThrow(sha256(email == null ? "" : email.trim().toLowerCase(Locale.ROOT)));
  }

  @Override
  protected RuntimeException createRateLimitException(long retryAfterSeconds) {
    return new TooManyPasswordResetRequestsException(retryAfterSeconds);
  }

  private static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 no disponible", ex);
    }
  }
}
