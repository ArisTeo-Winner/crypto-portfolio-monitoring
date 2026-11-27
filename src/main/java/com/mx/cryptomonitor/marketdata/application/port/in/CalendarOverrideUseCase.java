package com.mx.cryptomonitor.marketdata.application.port.in;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarCommandResult;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarOverrideResponse;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

/** Ajustes de un solo día con evidencia (ADR-0043 D2, ADR-0042 R1). */
public interface CalendarOverrideUseCase {

  CalendarCommandResult<CalendarOverrideResponse> create(
      Market market,
      LocalDate date,
      HolidayVerdict verdict,
      LocalTime earlyClose,
      String reason,
      String evidenceUrl,
      UUID actor,
      String idempotencyKey);

  CalendarOverrideResponse revoke(
      Market market, UUID overrideId, long expectedVersion, String reason, UUID actor);
}
