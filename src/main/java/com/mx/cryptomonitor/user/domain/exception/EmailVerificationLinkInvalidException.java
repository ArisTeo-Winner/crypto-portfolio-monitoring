package com.mx.cryptomonitor.user.domain.exception;

/** Enlace de verificación inexistente, vencido o ya usado: un solo error a propósito (ADR-0057). */
public class EmailVerificationLinkInvalidException extends RuntimeException {

  public EmailVerificationLinkInvalidException() {
    super("Invalid or expired email verification link");
  }
}
