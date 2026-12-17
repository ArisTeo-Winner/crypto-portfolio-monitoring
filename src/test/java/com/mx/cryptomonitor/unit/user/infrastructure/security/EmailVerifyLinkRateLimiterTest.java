package com.mx.cryptomonitor.unit.user.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.domain.exception.TooManyEmailVerifyRequestsException;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.EmailVerifyLinkRateLimiter;

class EmailVerifyLinkRateLimiterTest {

  private final long now = 1_000_000L;

  @Test
  void hammeringOneTokenIsCutWithoutAffectingOtherTokens() {
    EmailVerifyLinkRateLimiter limiter =
        new EmailVerifyLinkRateLimiter(true, 2, 900, 100, 60, () -> now);

    limiter.validateOrThrow("token-a");
    limiter.validateOrThrow("token-a");
    assertThatThrownBy(() -> limiter.validateOrThrow("token-a"))
        .isInstanceOf(TooManyEmailVerifyRequestsException.class);
    assertThatCode(() -> limiter.validateOrThrow("token-b")).doesNotThrowAnyException();
  }

  @Test
  void theGlobalCapStopsEnumerationAcrossTokens() {
    EmailVerifyLinkRateLimiter limiter =
        new EmailVerifyLinkRateLimiter(true, 5, 900, 3, 60, () -> now);

    limiter.validateOrThrow("t1");
    limiter.validateOrThrow("t2");
    limiter.validateOrThrow("t3");
    assertThatThrownBy(() -> limiter.validateOrThrow("t4"))
        .isInstanceOf(TooManyEmailVerifyRequestsException.class);
  }

  @Test
  void disabledNeverThrows() {
    EmailVerifyLinkRateLimiter limiter =
        new EmailVerifyLinkRateLimiter(false, 1, 900, 1, 60, () -> now);

    limiter.validateOrThrow("t");
    assertThatCode(() -> limiter.validateOrThrow("t")).doesNotThrowAnyException();
  }
}
