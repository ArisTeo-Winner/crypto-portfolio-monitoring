package com.mx.cryptomonitor.user.domain.exception;

/** Transición inválida de la solicitud de eliminación (ADR-0058 D1). */
public class AccountDeletionStateException extends RuntimeException {

  public AccountDeletionStateException(String message) {
    super(message);
  }
}
