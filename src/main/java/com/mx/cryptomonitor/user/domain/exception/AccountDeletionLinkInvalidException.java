package com.mx.cryptomonitor.user.domain.exception;

/** Enlace de confirmación inexistente, vencido, usado o reemplazado (ADR-0058 D3). */
public class AccountDeletionLinkInvalidException extends RuntimeException {

  public AccountDeletionLinkInvalidException() {
    super("Invalid account deletion link");
  }
}
