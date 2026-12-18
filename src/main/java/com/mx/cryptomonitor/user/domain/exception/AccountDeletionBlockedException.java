package com.mx.cryptomonitor.user.domain.exception;

/**
 * La base rechazó borrar la cuenta porque otros datos todavía la referencian (ADR-0058 P3: tablas
 * con FK hacia {@code users} sin cascada). El borrado se revierte completo; el flujo definitivo es
 * la saga de ADR-0058 F2.
 */
public class AccountDeletionBlockedException extends RuntimeException {

  public AccountDeletionBlockedException(Throwable cause) {
    super("Account deletion blocked by data that still references the user", cause);
  }
}
