package com.mx.cryptomonitor.user.domain.exception;

public class TooManyAccountDeletionRequestsException extends RuntimeException {

  private final long retryAfterSeconds;

  public TooManyAccountDeletionRequestsException(long retryAfterSeconds) {
    super("Too many account deletion requests");
    this.retryAfterSeconds = Math.max(1L, retryAfterSeconds);
  }

  public long getRetryAfterSeconds() {
    return retryAfterSeconds;
  }
}
