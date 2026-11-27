package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarIngestionService;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarMetrics;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.CalendarChange;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.SourceReport;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class MarketCalendarIngestionServiceTest {

  private static final Clock NOW =
      Clock.fixed(Instant.parse("2026-11-26T18:00:00Z"), ZoneOffset.UTC);
  private static final CalendarChange NO_CHANGE = new CalendarChange(0, 0, 0, Map.of());

  private final HolidayCalendarSource rules = source(HolidaySource.BMV_RULES);
  private final HolidayCalendarSource fmp = source(HolidaySource.FMP);
  private final HolidayCalendarSource apiNinjas = source(HolidaySource.API_NINJAS);
  private final MarketCalendarWriter writer = mock(MarketCalendarWriter.class);
  private final MarketHolidayObservationRepository observations =
      mock(MarketHolidayObservationRepository.class);

  @Test
  void aFailingSourceDoesNotStopTheOthersAndOneThatCoveredNothingIsNotReported() {
    LocalDate from = LocalDate.of(2026, 1, 1);
    LocalDate to = LocalDate.of(2026, 12, 31);
    when(rules.observe(Market.MX_BMV, from, to))
        .thenReturn(
            new HolidaySnapshot(
                from,
                to,
                List.of(
                    HolidayObservation.closed(
                        Market.MX_BMV, LocalDate.of(2026, 11, 2), HolidaySource.BMV_RULES, "x"))));
    when(fmp.observe(Market.MX_BMV, from, to)).thenThrow(new IllegalStateException("401"));
    when(apiNinjas.observe(Market.MX_BMV, from, to)).thenReturn(HolidaySnapshot.nothingCovered());
    when(writer.apply(eq(Market.MX_BMV), eq(from), eq(to), anyList())).thenReturn(NO_CHANGE);

    service(true).ingest(Market.MX_BMV, from, to);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<SourceReport>> reports = ArgumentCaptor.forClass(List.class);
    verify(writer).apply(eq(Market.MX_BMV), eq(from), eq(to), reports.capture());
    assertThat(reports.getValue())
        .extracting(SourceReport::source)
        .containsExactly(HolidaySource.BMV_RULES);
  }

  @Test
  void firstStartLoadsTheWholeBmvHistoryFrom2006() {
    when(observations.existsByMarketAndSourceAndHolidayDateLessThanEqual(
            "MX_BMV", HolidaySource.BMV_RULES, LocalDate.of(2007, 1, 1)))
        .thenReturn(false);
    givenSourcesCoverNothing();

    service(true).onStartup();

    verify(writer)
        .apply(
            eq(Market.MX_BMV),
            eq(LocalDate.of(2006, 1, 1)),
            eq(LocalDate.of(2027, 12, 31)),
            anyList());
  }

  @Test
  void laterStartsOnlyRefreshTheMonthlyWindow() {
    when(observations.existsByMarketAndSourceAndHolidayDateLessThanEqual(
            "MX_BMV", HolidaySource.BMV_RULES, LocalDate.of(2007, 1, 1)))
        .thenReturn(true);
    givenSourcesCoverNothing();

    service(true).onStartup();

    verify(writer)
        .apply(
            eq(Market.MX_BMV),
            eq(LocalDate.of(2025, 11, 26)),
            eq(LocalDate.of(2028, 12, 31)),
            anyList());
  }

  @Test
  void theUsHistoryCountsAsLoadedWhenFmpHasEvidenceOlderThanTwoYears() {
    when(observations.existsByMarketAndSourceAndHolidayDateLessThanEqual(
            "US_EQUITY", HolidaySource.FMP, LocalDate.of(2024, 11, 26)))
        .thenReturn(true);
    when(writer.apply(any(), any(), any(), anyList())).thenReturn(NO_CHANGE);

    new MarketCalendarIngestionService(
            List.of(), writer, observations, holidays, metrics, NOW, true, Set.of(Market.US_EQUITY))
        .onStartup();

    verify(writer)
        .apply(
            eq(Market.US_EQUITY),
            eq(LocalDate.of(2025, 11, 26)),
            eq(LocalDate.of(2028, 12, 31)),
            anyList());
  }

  @Test
  void disabledIngestionDoesNothing() {
    service(false).onStartup();
    service(false).scheduledRefresh();

    verify(writer, never()).apply(any(), any(), any(), anyList());
  }

  private void givenSourcesCoverNothing() {
    for (HolidayCalendarSource s : List.of(rules, fmp, apiNinjas)) {
      when(s.observe(any(), any(), any())).thenReturn(HolidaySnapshot.nothingCovered());
    }
    when(writer.apply(any(), any(), any(), anyList())).thenReturn(NO_CHANGE);
  }

  @Test
  void dailyVerificationOnlyAsksTheEvidenceSourceForTheLastDays() {
    HolidayCalendarSource banxico = source(HolidaySource.BANXICO_FIX);
    when(banxico.kind()).thenReturn(HolidayCalendarSource.SourceKind.EVIDENCE);
    when(rules.kind()).thenReturn(HolidayCalendarSource.SourceKind.RULES);
    when(banxico.observe(any(), any(), any())).thenReturn(HolidaySnapshot.nothingCovered());
    when(writer.apply(any(), any(), any(), anyList())).thenReturn(NO_CHANGE);

    new MarketCalendarIngestionService(
            List.of(rules, banxico),
            writer,
            observations,
            holidays,
            metrics,
            NOW,
            true,
            Set.of(Market.MX_BMV))
        .dailyVerification();

    verify(banxico).observe(Market.MX_BMV, LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 25));
    verify(rules, never()).observe(any(), any(), any());
  }

  @Test
  void aRejectedCredentialIsCountedAsUnauthorized() {
    LocalDate day = LocalDate.of(2026, 1, 1);
    when(fmp.observe(any(), any(), any())).thenThrow(new Unauthorized());
    when(rules.observe(any(), any(), any())).thenReturn(HolidaySnapshot.nothingCovered());
    when(apiNinjas.observe(any(), any(), any())).thenReturn(HolidaySnapshot.nothingCovered());
    when(writer.apply(any(), any(), any(), anyList())).thenReturn(NO_CHANGE);

    service(true).ingest(Market.MX_BMV, day, day);

    assertThat(
            registry
                .get("marketdata.calendar.source.fetch")
                .tag("source", "FMP")
                .tag("outcome", "unauthorized")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  // Mismo nombre simple que la excepción de WebClient para un 401.
  private static final class Unauthorized extends RuntimeException {}

  private final MarketHolidayRepository holidays = mock(MarketHolidayRepository.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final MarketCalendarMetrics metrics = new MarketCalendarMetrics(registry);

  private MarketCalendarIngestionService service(boolean enabled) {
    return new MarketCalendarIngestionService(
        List.of(rules, fmp, apiNinjas),
        writer,
        observations,
        holidays,
        metrics,
        NOW,
        enabled,
        Set.of(Market.MX_BMV));
  }

  private static HolidayCalendarSource source(HolidaySource id) {
    HolidayCalendarSource source = mock(HolidayCalendarSource.class);
    when(source.source()).thenReturn(id);
    when(source.supports(Market.MX_BMV)).thenReturn(true);
    return source;
  }
}
