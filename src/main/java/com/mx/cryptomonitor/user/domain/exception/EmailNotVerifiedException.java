package com.mx.cryptomonitor.user.domain.exception;

/** La acción exige un correo verificado (ADR-0058 D3): el código no va a un buzón sin probar. */
public class EmailNotVerifiedException extends RuntimeException {

  public EmailNotVerifiedException() {
    super("Email is not verified");
  }
}
