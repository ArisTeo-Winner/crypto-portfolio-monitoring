package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Código de verificación de correo (ADR-0057 D2.1). */
public record VerifyEmailCodeRequest(
    @NotBlank(message = "code is mandatory")
        @Pattern(regexp = "^\\d{6}$", message = "code must be 6 digits")
        String code) {

  @Override
  public String toString() {
    return "VerifyEmailCodeRequest[code=<redacted>]";
  }
}
