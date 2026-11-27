package com.mx.cryptomonitor.marketdata.application.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.ResolutionStatus;

/**
 * Estado del calendario de un año (ADR-0043 D3): qué días se aplican y por qué, dónde no coinciden
 * las fuentes, qué revisó cada una y la publicación oficial vigente.
 */
public record CalendarYearStatusResponse(
    Market market,
    int year,
    Official official,
    List<AppliedDay> holidays,
    List<Disagreement> disagreements,
    List<Coverage> coverage,
    List<CalendarOverrideResponse> activeOverrides) {

  public record Official(UUID publicationId, int version, Instant publishedAt, String sourceUrl) {}

  public record AppliedDay(
      LocalDate date, String name, LocalTime earlyClose, String status, List<String> sources) {}

  public record Disagreement(
      LocalDate date,
      HolidayVerdict decided,
      ResolutionStatus status,
      List<HolidaySource> supporting,
      List<HolidaySource> against) {}

  public record Coverage(HolidaySource source, LocalDate firstObserved, LocalDate lastObserved) {}
}
