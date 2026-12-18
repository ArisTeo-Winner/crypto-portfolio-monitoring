package com.mx.cryptomonitor.user.domain.exception;

/**
 * ADR-0058 F3: el borrado inmediato de {@code DELETE /api/v1/users/me} quedó retirado; la cuenta
 * solo se elimina con el flujo verificado de {@code /api/v1/me/account/deletion}.
 */
public class AccountDeletionRequiresVerificationException extends RuntimeException {

  public AccountDeletionRequiresVerificationException() {
    super("Account deletion requires the verified flow");
  }
}
