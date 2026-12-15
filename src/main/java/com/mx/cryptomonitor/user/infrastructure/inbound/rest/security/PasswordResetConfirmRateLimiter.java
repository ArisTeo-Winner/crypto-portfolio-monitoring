package com.mx.cryptomonitor.user.infrastructure.inbound.rest.security;

import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.AbstractRequestRateLimiter;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.HttpRequestClientKeyResolver;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.RateLimitStore;
import com.mx.cryptomonitor.user.domain.exception.TooManyPasswordResetRequestsException;

/** Límite por IP del canje de token de recuperación (ADR-0055). */
@Component
public class PasswordResetConfirmRateLimiter extends AbstractRequestRateLimiter {

  private static final String NAMESPACE = "password-reset-confirm";

  @Autowired
  public PasswordResetConfirmRateLimiter(
      RateLimitStore rateLimitStore,
      HttpRequestClientKeyResolver clientKeyResolver,
      @Value("${security.password-reset-confirm-rate-limit.enabled:true}") boolean enabled,
      @Value("${security.password-reset-confirm-rate-limit.max-attempts:10}") int maxAttempts,
      @Value("${security.password-reset-confirm-rate-limit.window-seconds:900}")
          long windowSeconds) {
    super(NAMESPACE, enabled, maxAttempts, windowSeconds, null, rateLimitStore, clientKeyResolver);
    validateConfig(maxAttempts, windowSeconds);
  }

  public PasswordResetConfirmRateLimiter(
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

  @Override
  protected RuntimeException createRateLimitException(long retryAfterSeconds) {
    return new TooManyPasswordResetRequestsException(retryAfterSeconds);
  }
}
