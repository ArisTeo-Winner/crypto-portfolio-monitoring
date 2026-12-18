package com.mx.cryptomonitor.user.domain.exception;

/** Enlace de cancelación inexistente, vencido, usado o con el borrado ya iniciado (ADR-0058 D2). */
public class AccountDeletionCancelLinkInvalidException extends RuntimeException {

  public AccountDeletionCancelLinkInvalidException() {
    super("Invalid account deletion cancel link");
  }
}
