package com.mx.cryptomonitor.user.domain.exception;

/** Código incorrecto, vencido o agotado: un solo error para los tres (ADR-0058 D3). */
public class AccountDeletionCodeInvalidException extends RuntimeException {

  private final int attemptsRemaining;

  public AccountDeletionCodeInvalidException(int attemptsRemaining) {
    super("Invalid account deletion code");
    this.attemptsRemaining = Math.max(0, attemptsRemaining);
  }

  public int getAttemptsRemaining() {
    return attemptsRemaining;
  }
}
