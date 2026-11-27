package com.mx.cryptomonitor.marketdata.application.dto.request;

import java.time.LocalDate;
import java.time.LocalTime;

import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Ajuste de un solo día con evidencia (ADR-0043 D2). */
public record CalendarOverrideRequest(
    @Schema(example = "2027-03-03") @NotNull LocalDate date,
    @Schema(example = "CLOSED") @NotNull HolidayVerdict verdict,
    LocalTime earlyClose,
    @Schema(example = "Cierre extraordinario anunciado por la BMV") @NotBlank @Size(max = 500)
        String reason,
    @Schema(example = "https://www.bmv.com.mx/es/comunicados/...") @NotBlank @Size(max = 512)
        String evidenceUrl) {}
