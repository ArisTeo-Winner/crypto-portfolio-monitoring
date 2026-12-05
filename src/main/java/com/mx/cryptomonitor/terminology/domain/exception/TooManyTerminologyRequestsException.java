package com.mx.cryptomonitor.terminology.domain.exception;

/** Demasiadas consultas de terminología desde un mismo cliente (429, ADR-0049 D6). */
public class TooManyTerminologyRequestsException extends RuntimeException {

  private final long retryAfterSeconds;

  public TooManyTerminologyRequestsException(long retryAfterSeconds) {
    super("Too many terminology requests.");
    this.retryAfterSeconds = retryAfterSeconds;
  }

  public long getRetryAfterSeconds() {
    return retryAfterSeconds;
  }
}
