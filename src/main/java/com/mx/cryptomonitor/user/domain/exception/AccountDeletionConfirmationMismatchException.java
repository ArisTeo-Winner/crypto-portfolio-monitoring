package com.mx.cryptomonitor.user.domain.exception;

/** La frase escrita no coincide con la del idioma (ADR-0058 D2). */
public class AccountDeletionConfirmationMismatchException extends RuntimeException {

  public AccountDeletionConfirmationMismatchException() {
    super("Account deletion confirmation phrase does not match");
  }
}
