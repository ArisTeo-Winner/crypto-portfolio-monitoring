package com.mx.cryptomonitor.user.domain.exception;

/** Login de una cuenta en periodo de gracia (ADR-0058 D1): se cancela desde el correo. */
public class AccountDeletionPendingException extends RuntimeException {

  public AccountDeletionPendingException() {
    super("Account is scheduled for deletion");
  }
}
