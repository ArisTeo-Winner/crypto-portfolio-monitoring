package com.mx.cryptomonitor.user.domain.exception;

/** Código de verificación incorrecto, vencido o agotado: un solo error a propósito (ADR-0057). */
public class EmailVerificationCodeInvalidException extends RuntimeException {

  public EmailVerificationCodeInvalidException() {
    super("Invalid or expired email verification code");
  }
}
