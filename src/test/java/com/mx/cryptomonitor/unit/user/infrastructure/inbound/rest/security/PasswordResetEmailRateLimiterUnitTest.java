package com.mx.cryptomonitor.unit.user.infrastructure.inbound.rest.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.PasswordResetEmailRateLimiter;

class PasswordResetEmailRateLimiterUnitTest {

  private final AtomicLong clock = new AtomicLong(1_000_000L);

  @Test
  void sameEmailInAnyCaseSharesTheLimit() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(true, 3, 3600, clock::get);

    assertThat(limiter.tryAcquire("ana@example.com")).isTrue();
    assertThat(limiter.tryAcquire(" ANA@example.com ")).isTrue();
    assertThat(limiter.tryAcquire("Ana@Example.com")).isTrue();

    assertThat(limiter.tryAcquire("ana@example.com"))
        .as("pasado el límite no lanza: el controlador responde 202 sin enviar")
        .isFalse();
  }

  @Test
  void otherEmailsAreNotAffected() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(true, 1, 3600, clock::get);

    assertThat(limiter.tryAcquire("ana@example.com")).isTrue();

    assertThat(limiter.tryAcquire("luis@example.com")).isTrue();
  }

  @Test
  void limitResetsAfterTheWindow() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(true, 1, 3600, clock::get);

    assertThat(limiter.tryAcquire("ana@example.com")).isTrue();
    clock.addAndGet(3_601_000L);

    assertThat(limiter.tryAcquire("ana@example.com")).isTrue();
  }

  @Test
  void disabledLimiterNeverThrows() {
    PasswordResetEmailRateLimiter limiter =
        new PasswordResetEmailRateLimiter(false, 1, 3600, clock::get);

    assertThat(limiter.tryAcquire("ana@example.com")).isTrue();

    assertThat(limiter.tryAcquire("ana@example.com")).isTrue();
  }
}
