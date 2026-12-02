package com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest.security;

import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.ratebook.domain.exception.TooManyRatebookAdminRequestsException;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.AbstractRequestRateLimiter;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.HttpRequestClientKeyResolver;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.RateLimitStore;

/** Límite de escrituras en la administración del tarifario (ADR-0047 D5). */
@Component
public class AdminRatebookRateLimiter extends AbstractRequestRateLimiter {

  private static final String NAMESPACE = "admin-ratebook";

  @Autowired
  public AdminRatebookRateLimiter(
      RateLimitStore rateLimitStore,
      HttpRequestClientKeyResolver clientKeyResolver,
      @Value("${security.admin-ratebook-rate-limit.enabled:true}") boolean enabled,
      @Value("${security.admin-ratebook-rate-limit.max-attempts:20}") int maxAttempts,
      @Value("${security.admin-ratebook-rate-limit.window-seconds:60}") long windowSeconds) {
    super(NAMESPACE, enabled, maxAttempts, windowSeconds, null, rateLimitStore, clientKeyResolver);
    validateConfig(maxAttempts, windowSeconds);
  }

  AdminRatebookRateLimiter(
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
    return new TooManyRatebookAdminRequestsException(retryAfterSeconds);
  }
}
