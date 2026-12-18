package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Código de 6 dígitos de C1 (ADR-0058). */
public record ConfirmAccountDeletionCodeRequest(
    @NotBlank(message = "code is mandatory")
        @Pattern(regexp = "^[0-9]{6}$", message = "code must have 6 digits")
        String code) {

  @Override
  public String toString() {
    return "ConfirmAccountDeletionCodeRequest[code=<redacted>]";
  }
}
