package com.mx.cryptomonitor.user.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Paso 1 de ADR-0058: frase escrita del idioma; el backend la vuelve a validar. */
public record RequestAccountDeletionRequest(
    @NotNull(message = "confirmation is mandatory") @Size(max = 64) String confirmation,
    @NotBlank(message = "locale is mandatory")
        @Pattern(regexp = "^(es|en)$", message = "locale must be es or en")
        String locale) {}
