package com.mx.cryptomonitor.marketdata.application.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

/** Ajuste de un día (ADR-0043 D2). */
public record CalendarOverrideResponse(
    UUID id,
    Market market,
    LocalDate date,
    HolidayVerdict verdict,
    LocalTime earlyClose,
    String reason,
    String evidenceUrl,
    String status,
    UUID createdBy,
    Instant createdAt,
    UUID revokedBy,
    Instant revokedAt,
    String revokeReason,
    @JsonIgnore long rowVersion) {}
