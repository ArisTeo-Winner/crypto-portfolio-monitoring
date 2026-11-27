package com.mx.cryptomonitor.marketdata.application.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Motivo obligatorio para retirar una publicación o revocar un ajuste (ADR-0043 D3). */
public record CalendarReasonRequest(@NotBlank @Size(max = 500) String reason) {}
