package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarQueryPort.MarketSession;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarQueryService;
import com.mx.cryptomonitor.marketdata.application.service.TradingCalendarService;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

/**
 * Sesión de mercado por listado (ADR-0040 F4) con el calendario real de ADR-0012. Caso: lunes
 * 2026-11-02, Día de Muertos. La BMV no operó y NYSE sí.
 */
class MarketCalendarQueryServiceTest {

  // 11:00 en Nueva York y 10:00 en Ciudad de México.
  private static final Instant DIA_DE_MUERTOS = Instant.parse("2026-11-02T16:00:00Z");

  private final MarketHolidayRepository holidays = mock(MarketHolidayRepository.class);
  private final Clock clock = Clock.fixed(DIA_DE_MUERTOS, ZoneOffset.UTC);
  private final MarketCalendarQueryService service =
      new MarketCalendarQueryService(new TradingCalendarService(holidays, clock), clock);

  @Test
  void sicListingIsClosedOnABmvHolidayWhileNyseTrades() {
    when(holidays.findByMarket(any())).thenReturn(List.of());
    when(holidays.findByMarket("MX_BMV"))
        .thenReturn(
            List.of(
                MarketHolidayEntity.builder()
                    .market("MX_BMV")
                    .holidayDate(LocalDate.of(2026, 11, 2))
                    .name("Dia de Muertos")
                    .build()));

    MarketSession sic = service.sessionFor("XMEX", "MXN").orElseThrow();
    MarketSession nasdaq = service.sessionFor("XNAS", "USD").orElseThrow();

    assertThat(sic.market()).isEqualTo("BMV");
    assertThat(sic.open()).isFalse();
    assertThat(sic.reasonCode()).isEqualTo("HOLIDAY");
    assertThat(nasdaq.market()).isEqualTo("NYSE");
    assertThat(nasdaq.open()).isTrue();
  }

  @Test
  void withoutMicTheQuoteCurrencyDecidesAndForeignOrUnknownHaveNoCalendar() {
    when(holidays.findByMarket(any())).thenReturn(List.of());

    assertThat(service.sessionFor(null, "MXN")).map(MarketSession::market).contains("BMV");
    assertThat(service.sessionFor(null, "USD")).map(MarketSession::market).contains("NYSE");
    assertThat(service.sessionFor("XLON", "GBX")).isEmpty();
    assertThat(service.sessionFor(null, null)).isEmpty();
  }
}
