package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** Lo que el administrador captura del portal de la bolsa (ADR-0043 D3). */
public record OfficialCalendarDraft(
    String sourceUrl,
    LocalDate sourceCapturedAt,
    String evidenceSha256,
    String notes,
    List<Day> holidays) {

  public OfficialCalendarDraft {
    holidays = holidays == null ? List.of() : List.copyOf(holidays);
  }

  public record Day(LocalDate date, String name, LocalTime earlyClose) {}
}
