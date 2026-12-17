package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Token del botón del correo de verificación (ADR-0057 D2.1c). 32 bytes en Base64 URL. */
public record VerifyEmailLinkRequest(
    @NotBlank(message = "token is mandatory")
        @Pattern(regexp = "^[A-Za-z0-9_-]{43}$", message = "token is malformed")
        String token) {

  @Override
  public String toString() {
    return "VerifyEmailLinkRequest[token=<redacted>]";
  }
}
