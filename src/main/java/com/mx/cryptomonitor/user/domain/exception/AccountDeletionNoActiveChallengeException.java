package com.mx.cryptomonitor.user.domain.exception;

/** No hay código vigente: hay que volver a pedir la eliminación (ADR-0058 D2). */
public class AccountDeletionNoActiveChallengeException extends RuntimeException {

  public AccountDeletionNoActiveChallengeException() {
    super("No active account deletion challenge");
  }
}
