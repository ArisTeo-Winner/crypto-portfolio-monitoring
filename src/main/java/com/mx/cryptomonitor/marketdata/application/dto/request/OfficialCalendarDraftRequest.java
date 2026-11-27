package com.mx.cryptomonitor.marketdata.application.dto.request;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarDraft;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Borrador del calendario oficial capturado del portal de la bolsa (ADR-0043 D3). */
public record OfficialCalendarDraftRequest(
    @Schema(example = "https://www.bmv.com.mx/es/mercados/calendario") @NotBlank @Size(max = 512)
        String sourceUrl,
    @Schema(example = "2026-12-03") @NotNull LocalDate sourceCapturedAt,
    @Schema(description = "SHA-256 opcional de la captura o PDF guardado aparte")
        @Pattern(regexp = "^[0-9a-f]{64}$")
        String evidenceSha256,
    @Size(max = 500) String notes,
    @NotEmpty @Size(max = 40) List<@Valid @NotNull Day> holidays) {

  public record Day(
      @Schema(example = "2027-01-01") @NotNull LocalDate date,
      @Schema(example = "Año Nuevo") @NotBlank @Size(max = 120) String name,
      @Schema(description = "Solo mercados con medio día; la BMV no lo tiene")
          LocalTime earlyClose) {}

  public OfficialCalendarDraft toDraft() {
    return new OfficialCalendarDraft(
        sourceUrl,
        sourceCapturedAt,
        evidenceSha256,
        notes,
        holidays.stream()
            .map(d -> new OfficialCalendarDraft.Day(d.date(), d.name(), d.earlyClose()))
            .toList());
  }
}
