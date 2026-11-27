package com.mx.cryptomonitor.marketdata.application.dto.response;

import java.time.LocalDate;
import java.util.List;

import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;

/**
 * Impacto de un borrador antes de publicarlo (ADR-0043 D3): qué cambia contra el calendario vigente
 * y qué dicen las demás fuentes. Solo cuenta días entre semana.
 */
public record CalendarPreviewResponse(
    Summary summary, Diff againstCurrent, List<Witness> againstWitnesses, List<String> warnings) {

  public record Summary(int holidays, int weekdayClosures, List<LocalDate> weekendNoEffect) {}

  public record Diff(
      List<LocalDate> added, List<LocalDate> removed, List<LocalDate> renamedOrChanged) {}

  public record Witness(
      HolidaySource source,
      int agree,
      List<LocalDate> onlyInPublication,
      List<LocalDate> onlyInSource) {}
}
