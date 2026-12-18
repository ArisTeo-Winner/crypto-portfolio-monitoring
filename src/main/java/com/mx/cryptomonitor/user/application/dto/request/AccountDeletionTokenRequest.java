package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Token del botón de C1 o de C2 (ADR-0058). 32 bytes en Base64 URL. */
public record AccountDeletionTokenRequest(
    @NotBlank(message = "token is mandatory")
        @Pattern(regexp = "^[A-Za-z0-9_-]{43}$", message = "token is malformed")
        String token) {

  @Override
  public String toString() {
    return "AccountDeletionTokenRequest[token=<redacted>]";
  }
}
