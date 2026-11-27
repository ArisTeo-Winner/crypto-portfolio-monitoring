package com.mx.cryptomonitor.marketdata.application.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarStatus;

/** Una versión del calendario oficial con su vista previa (ADR-0043 D3). */
public record OfficialCalendarPublicationResponse(
    UUID id,
    Market market,
    int year,
    int version,
    OfficialCalendarStatus status,
    String sourceUrl,
    LocalDate sourceCapturedAt,
    String evidenceSha256,
    String notes,
    List<Day> holidays,
    UUID createdBy,
    Instant createdAt,
    UUID publishedBy,
    Instant publishedAt,
    String closeReason,
    @JsonIgnore long rowVersion,
    CalendarPreviewResponse preview) {

  public record Day(LocalDate date, String name, LocalTime earlyClose) {}
}
