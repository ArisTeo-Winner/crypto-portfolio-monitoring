package com.mx.cryptomonitor.user.domain.exception;

/**
 * El token de recuperación no existe, venció o ya se usó (ADR-0055). Un solo motivo hacia afuera, a
 * propósito: no se distingue cuál de los tres para no dar pistas.
 */
public class PasswordResetTokenInvalidException extends RuntimeException {

  public PasswordResetTokenInvalidException() {
    super("Password reset token is invalid or expired");
  }
}
