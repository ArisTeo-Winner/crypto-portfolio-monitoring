package com.mx.cryptomonitor.marketdata.domain.exception;

public class TooManyCalendarAdminRequestsException extends RuntimeException {

  private final long retryAfterSeconds;

  public TooManyCalendarAdminRequestsException(long retryAfterSeconds) {
    super("Too many market calendar admin requests.");
    this.retryAfterSeconds = retryAfterSeconds;
  }

  public long getRetryAfterSeconds() {
    return retryAfterSeconds;
  }
}
