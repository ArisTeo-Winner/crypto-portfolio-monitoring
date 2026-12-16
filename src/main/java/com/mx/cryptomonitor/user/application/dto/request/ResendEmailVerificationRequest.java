package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.Pattern;

/** Reenvío del código de verificación; {@code locale} elige el idioma del correo. */
public record ResendEmailVerificationRequest(
    @Pattern(regexp = "^(es|en)$", message = "locale must be es or en") String locale) {}
