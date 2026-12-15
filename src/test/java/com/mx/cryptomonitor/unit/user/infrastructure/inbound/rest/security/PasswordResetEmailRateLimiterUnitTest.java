package com.mx.cryptomonitor.unit.user.infrastructure.inbound.rest.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.domain.exception.TooManyPasswordResetRequestsException;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.PasswordResetEmailRateLimiter;

class PasswordResetEmailRateLimiterUnitTest {

  private final AtomicLong clock = new AtomicLong(1_000_000L);

  @Test
  void sameEmailInAnyCaseSharesTheLimit() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(true, 3, 3600, clock::get);

    limiter.validateEmailOrThrow("ana@example.com");
    limiter.validateEmailOrThrow(" ANA@example.com ");
    limiter.validateEmailOrThrow("Ana@Example.com");

    assertThatThrownBy(() -> limiter.validateEmailOrThrow("ana@example.com"))
        .isInstanceOf(TooManyPasswordResetRequestsException.class);
  }

  @Test
  void otherEmailsAreNotAffected() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(true, 1, 3600, clock::get);

    limiter.validateEmailOrThrow("ana@example.com");

    assertThatCode(() -> limiter.validateEmailOrThrow("luis@example.com"))
        .doesNotThrowAnyException();
  }

  @Test
  void limitResetsAfterTheWindow() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(true, 1, 3600, clock::get);

    limiter.validateEmailOrThrow("ana@example.com");
    clock.addAndGet(3_601_000L);

    assertThatCode(() -> limiter.validateEmailOrThrow("ana@example.com"))
        .doesNotThrowAnyException();
  }

  @Test
  void disabledLimiterNeverThrows() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(false, 1, 3600, clock::get);

    limiter.validateEmailOrThrow("ana@example.com");

    assertThatCode(() -> limiter.validateEmailOrThrow("ana@example.com"))
        .doesNotThrowAnyException();
  }
}
