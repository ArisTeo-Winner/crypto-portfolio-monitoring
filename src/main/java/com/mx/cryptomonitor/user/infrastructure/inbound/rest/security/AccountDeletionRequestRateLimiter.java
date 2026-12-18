package com.mx.cryptomonitor.user.infrastructure.inbound.rest.security;

import java.util.Locale;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.AbstractRequestRateLimiter;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.HttpRequestClientKeyResolver;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.RateLimitStore;
import com.mx.cryptomonitor.user.domain.exception.TooManyAccountDeletionRequestsException;

/**
 * Solicitudes de eliminación por cuenta (ADR-0058 D3): 3 por día. La llave es la identidad
 * autenticada, no la IP (ADR-0038).
 */
@Component
public class AccountDeletionRequestRateLimiter extends AbstractRequestRateLimiter {

  private static final String NAMESPACE = "account-deletion-request";

  @Autowired
  public AccountDeletionRequestRateLimiter(
      RateLimitStore rateLimitStore,
      HttpRequestClientKeyResolver clientKeyResolver,
      @Value("${security.account-deletion-request-rate-limit.enabled:true}") boolean enabled,
      @Value("${security.account-deletion-request-rate-limit.max-attempts:3}") int maxAttempts,
      @Value("${security.account-deletion-request-rate-limit.window-seconds:86400}")
          long windowSeconds) {
    super(NAMESPACE, enabled, maxAttempts, windowSeconds, null, rateLimitStore, clientKeyResolver);
    validateConfig(maxAttempts, windowSeconds);
  }

  public AccountDeletionRequestRateLimiter(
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
    validateKeyOrThrow(accountName == null ? "" : accountName.trim().toLowerCase(Locale.ROOT));
  }

  @Override
  protected RuntimeException createRateLimitException(long retryAfterSeconds) {
    return new TooManyAccountDeletionRequestsException(retryAfterSeconds);
  }
}
