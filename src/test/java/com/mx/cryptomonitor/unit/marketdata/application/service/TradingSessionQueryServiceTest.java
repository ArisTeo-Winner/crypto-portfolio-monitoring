package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.service.TradingCalendarService;
import com.mx.cryptomonitor.marketdata.application.service.TradingSessionQueryService;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketPhase;
import com.mx.cryptomonitor.marketdata.domain.model.MarketReasonCode;
import com.mx.cryptomonitor.marketdata.domain.model.MarketStatusSnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.MarketStatusSnapshot.NextChangeType;

/** Última sesión terminada por mercado (ADR-0034 D1, R4). Días hábiles: de lunes a viernes. */
class TradingSessionQueryServiceTest {

  private final TradingCalendarService calendar = mock(TradingCalendarService.class);

  @Test
  void openSessionMeansTheLastCompletedOneWasYesterday() {
    // Lunes 23-nov-2026, 11:00 en Nueva York: NYSE abierto hasta las 16:00.
    TradingSessionQueryService service = at("2026-11-23T16:00:00Z");
    givenStatus(Market.US_EQUITY, true, "2026-11-23T21:00:00Z");

    assertThat(service.lastCompletedSession("US")).contains(LocalDate.of(2026, 11, 20));
    assertThat(service.tradingToday("US")).contains(LocalDate.of(2026, 11, 23));
  }

  @Test
  void afterTheCloseTodayIsCompleted() {
    // Lunes 23-nov-2026, 17:00 en Ciudad de México: la BMV cerró a las 15:00.
    TradingSessionQueryService service = at("2026-11-23T23:00:00Z");
    givenStatus(Market.MX_BMV, false, "2026-11-24T14:30:00Z");

    assertThat(service.lastCompletedSession("MX")).contains(LocalDate.of(2026, 11, 23));
  }

  @Test
  void weekendGoesBackToFriday() {
    TradingSessionQueryService service = at("2026-11-22T18:00:00Z");
    givenStatus(Market.US_EQUITY, false, "2026-11-23T14:30:00Z");

    assertThat(service.lastCompletedSession("US")).contains(LocalDate.of(2026, 11, 20));
    assertThat(service.tradingToday("US")).isEmpty();
  }

  @Test
  void marketWithoutCalendarHasNoSessions() {
    assertThat(at("2026-11-22T18:00:00Z").lastCompletedSession("LN")).isEmpty();
  }

  @Test
  void aClosedDayIsWhateverTheReconciledCalendarSays() {
    TradingSessionQueryService service = at("2026-11-26T18:00:00Z");
    when(calendar.isTradingDay(Market.MX_BMV, LocalDate.of(2024, 9, 16))).thenReturn(false);

    assertThat(service.isClosedDay("MX", LocalDate.of(2024, 9, 16))).isTrue();
    assertThat(service.isClosedDay("MX", LocalDate.of(2024, 9, 17))).isFalse();
  }

  @Test
  void theRulesAreNoLongerAHiddenFallback() {
    // ADR-0042 D6: si la conciliación decidió que hubo sesión (p. ej. un ajuste manual), las reglas
    // de la BMV ya no la contradicen.
    TradingSessionQueryService service = at("2026-11-26T18:00:00Z");

    assertThat(service.isClosedDay("MX", LocalDate.of(2024, 9, 16))).isFalse();
  }

  @Test
  void weekendIsClosedAndAMarketWithoutCalendarNeverIs() {
    TradingSessionQueryService service = at("2026-11-26T18:00:00Z");

    assertThat(service.isClosedDay("MX", LocalDate.of(2026, 11, 21))).isTrue();
    assertThat(service.isClosedDay("LN", LocalDate.of(2026, 11, 21))).isFalse();
  }

  private TradingSessionQueryService at(String instant) {
    when(calendar.isTradingDay(any(), any()))
        .thenAnswer(
            inv -> {
              DayOfWeek day = inv.<LocalDate>getArgument(1).getDayOfWeek();
              return day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY;
            });
    return new TradingSessionQueryService(
        calendar, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
  }

  private void givenStatus(Market market, boolean open, String nextChangeAt) {
    when(calendar.statusAt(eq(market), any()))
        .thenReturn(
            new MarketStatusSnapshot(
                market,
                open ? MarketPhase.OPEN : MarketPhase.CLOSED,
                MarketReasonCode.REGULAR,
                open,
                open ? NextChangeType.CLOSE : NextChangeType.OPEN,
                Instant.parse(nextChangeAt)));
  }
}
