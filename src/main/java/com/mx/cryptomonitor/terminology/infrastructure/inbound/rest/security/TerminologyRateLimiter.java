package com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.security;

import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.AbstractRequestRateLimiter;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.HttpRequestClientKeyResolver;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.RateLimitStore;
import com.mx.cryptomonitor.terminology.domain.exception.TooManyTerminologyRequestsException;

/**
 * Límite de la API pública de terminología (ADR-0049 D6). Es alto a propósito: todas las peticiones
 * salen de las pocas IPs del BFF, y con ETag/304 y su caché el volumen real es bajo.
 */
@Component
public class TerminologyRateLimiter extends AbstractRequestRateLimiter {

  private static final String NAMESPACE = "terminology";

  @Autowired
  public TerminologyRateLimiter(
      RateLimitStore rateLimitStore,
      HttpRequestClientKeyResolver clientKeyResolver,
      @Value("${security.terminology-rate-limit.enabled:true}") boolean enabled,
      @Value("${security.terminology-rate-limit.max-attempts:600}") int maxAttempts,
      @Value("${security.terminology-rate-limit.window-seconds:60}") long windowSeconds) {
    super(NAMESPACE, enabled, maxAttempts, windowSeconds, null, rateLimitStore, clientKeyResolver);
    validateConfig(maxAttempts, windowSeconds);
  }

  TerminologyRateLimiter(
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
    return new TooManyTerminologyRequestsException(retryAfterSeconds);
  }
}
