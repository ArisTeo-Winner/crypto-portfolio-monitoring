package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Canje del token de recuperación por una contraseña nueva (ADR-0055). */
public record ResetPasswordRequest(
    @NotBlank(message = "Token is mandatory") @Size(max = 128, message = "Token too long")
        String token,
    @NotBlank(message = "New password is mandatory")
        @Size(min = 8, max = 128, message = "Password must be between 8 and 128 characters long")
        // Mismas reglas que el registro: 1 mayúscula, 1 minúscula, 1 dígito y 1 especial.
        @Pattern(
            regexp = "^(?=.*[0-9])(?=.*[a-z])(?=.*[A-Z])(?=.*[@#$%^&+=!]).{8,}$",
            message =
                "Password must be strong (use uppercase, lowercase, numbers, and special characters)")
        String newPassword) {

  @Override
  public String toString() {
    return "ResetPasswordRequest[credentials=<redacted>]";
  }
}
