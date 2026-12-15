package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Solicitud de recuperación de contraseña (ADR-0055). {@code locale} solo arma la ruta del enlace
 * del correo y elige su idioma; se valida contra una lista cerrada para no permitir rutas
 * arbitrarias en el enlace.
 */
public record ForgotPasswordRequest(
    @Email(message = "Email should be valid")
        @NotBlank(message = "Email is mandatory")
        @Size(max = 254, message = "Email too long")
        String email,
    @Pattern(regexp = "^(es|en)$", message = "locale must be es or en") String locale) {

  @Override
  public String toString() {
    return "ForgotPasswordRequest[email=<redacted>, locale=" + locale + "]";
  }
}
