package com.mx.cryptomonitor.user.infrastructure.inbound.rest.security;

import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.AbstractRequestRateLimiter;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.HttpRequestClientKeyResolver;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.RateLimitStore;
import com.mx.cryptomonitor.user.domain.exception.TooManyEmailVerifyRequestsException;

/**
 * Reenvíos del código de verificación por cuenta (ADR-0057 D2.1): 3 por hora. La llave es la
 * identidad autenticada, no la IP, así que no depende de {@code X-Forwarded-For}.
 */
@Component
public class EmailVerificationResendRateLimiter extends AbstractRequestRateLimiter {

  private static final String NAMESPACE = "email-verify-resend";

  @Autowired
  public EmailVerificationResendRateLimiter(
      RateLimitStore rateLimitStore,
      HttpRequestClientKeyResolver clientKeyResolver,
      @Value("${security.email-verify-resend-rate-limit.enabled:true}") boolean enabled,
      @Value("${security.email-verify-resend-rate-limit.max-attempts:3}") int maxAttempts,
      @Value("${security.email-verify-resend-rate-limit.window-seconds:3600}")
          long windowSeconds) {
    super(NAMESPACE, enabled, maxAttempts, windowSeconds, null, rateLimitStore, clientKeyResolver);
    validateConfig(maxAttempts, windowSeconds);
  }

  public EmailVerificationResendRateLimiter(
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

  public void validateAccountOrThrow(String accountName) {
    validateKeyOrThrow(accountName == null ? "" : accountName.trim().toLowerCase());
  }

  @Override
  protected RuntimeException createRateLimitException(long retryAfterSeconds) {
    return new TooManyEmailVerifyRequestsException(retryAfterSeconds);
  }
}
