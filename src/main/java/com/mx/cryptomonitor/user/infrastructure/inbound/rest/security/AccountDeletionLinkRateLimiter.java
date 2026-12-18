package com.mx.cryptomonitor.user.infrastructure.inbound.rest.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.AbstractRequestRateLimiter;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.HttpRequestClientKeyResolver;
import com.mx.cryptomonitor.shared.infrastructure.security.ratelimit.RateLimitStore;
import com.mx.cryptomonitor.user.domain.exception.TooManyAccountDeletionRequestsException;

/**
 * Límite de los enlaces públicos de ADR-0058 (confirmar con C1 y cancelar con C2). Detrás del BFF
 * todas las peticiones llegan con la IP de Vercel (ADR-0038): se limita por token (5 cada 15 min) y
 * con un tope global (300 por minuto). {@code kind} separa los contadores de cada enlace.
 */
@Component
public class AccountDeletionLinkRateLimiter {

  private static final String GLOBAL_KEY = "global";

  private final Window perToken;
  private final Window global;

  @Autowired
  public AccountDeletionLinkRateLimiter(
      RateLimitStore rateLimitStore,
      HttpRequestClientKeyResolver clientKeyResolver,
      @Value("${security.account-deletion-link-rate-limit.enabled:true}") boolean enabled,
      @Value("${security.account-deletion-link-rate-limit.per-token-max-attempts:5}")
          int perTokenMax,
      @Value("${security.account-deletion-link-rate-limit.per-token-window-seconds:900}")
          long perTokenWindow,
      @Value("${security.account-deletion-link-rate-limit.global-max-attempts:300}") int globalMax,
      @Value("${security.account-deletion-link-rate-limit.global-window-seconds:60}")
          long globalWindow) {
    this.perToken =
        new Window(
            "account-deletion-link-token",
            enabled,
            perTokenMax,
            perTokenWindow,
            rateLimitStore,
            clientKeyResolver);
    this.global =
        new Window(
            "account-deletion-link-global",
            enabled,
            globalMax,
            globalWindow,
            rateLimitStore,
            clientKeyResolver);
  }

  public AccountDeletionLinkRateLimiter(
      boolean enabled,
      int perTokenMax,
      long perTokenWindow,
      int globalMax,
      long globalWindow,
      LongSupplier clockMillis) {
    this.perToken =
        new Window(
            "account-deletion-link-token", enabled, perTokenMax, perTokenWindow, clockMillis);
    this.global =
        new Window("account-deletion-link-global", enabled, globalMax, globalWindow, clockMillis);
  }

  public void validateOrThrow(String kind, String rawToken) {
    global.validateKeyOrThrow(GLOBAL_KEY);
    perToken.validateKeyOrThrow(kind + ":" + sha256(rawToken == null ? "" : rawToken.trim()));
  }

  // La llave del límite nunca es el token en claro.
  private static String sha256(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  private static final class Window extends AbstractRequestRateLimiter {

    Window(
        String namespace,
        boolean enabled,
        int maxAttempts,
        long windowSeconds,
        RateLimitStore store,
        HttpRequestClientKeyResolver resolver) {
      super(namespace, enabled, maxAttempts, windowSeconds, null, store, resolver);
      validateConfig(maxAttempts, windowSeconds);
    }

    Window(
        String namespace,
        boolean enabled,
        int maxAttempts,
        long windowSeconds,
        LongSupplier clockMillis) {
      super(
          namespace,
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
      return new TooManyAccountDeletionRequestsException(retryAfterSeconds);
    }
  }
}
