package com.mx.cryptomonitor.user.domain.exception;

/** Reenvío antes de la espera o con los reenvíos agotados (ADR-0058 D2). */
public class AccountDeletionResendNotAllowedException extends RuntimeException {

  private final long retryAfterSeconds;

  public AccountDeletionResendNotAllowedException(long retryAfterSeconds) {
    super("Account deletion challenge resend not allowed yet");
    this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
  }

  public long getRetryAfterSeconds() {
    return retryAfterSeconds;
  }
}
