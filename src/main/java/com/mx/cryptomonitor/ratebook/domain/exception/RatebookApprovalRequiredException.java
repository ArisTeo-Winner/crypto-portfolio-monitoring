package com.mx.cryptomonitor.ratebook.domain.exception;

/** Cuatro ojos: quien creó el borrador no puede publicarlo (403). */
public class RatebookApprovalRequiredException extends RuntimeException {

  public RatebookApprovalRequiredException(String message) {
    super(message);
  }
}
