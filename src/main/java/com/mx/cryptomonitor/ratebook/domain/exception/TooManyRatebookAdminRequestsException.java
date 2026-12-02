package com.mx.cryptomonitor.ratebook.domain.exception;

/** Demasiadas escrituras en la administración del tarifario (429, ADR-0047 D5). */
public class TooManyRatebookAdminRequestsException extends RuntimeException {

  private final long retryAfterSeconds;

  public TooManyRatebookAdminRequestsException(long retryAfterSeconds) {
    super("Too many ratebook admin requests.");
    this.retryAfterSeconds = retryAfterSeconds;
  }

  public long getRetryAfterSeconds() {
    return retryAfterSeconds;
  }
}
