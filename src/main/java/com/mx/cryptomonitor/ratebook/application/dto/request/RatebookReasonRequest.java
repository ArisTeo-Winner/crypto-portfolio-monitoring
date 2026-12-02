package com.mx.cryptomonitor.ratebook.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Motivo obligatorio para retirar una versión publicada (ADR-0047 D3). */
public record RatebookReasonRequest(@NotBlank @Size(max = 500) String reason) {}
