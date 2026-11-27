package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.banxico;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnFxRateHistoryProviderPort;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.banxico.BanxicoFixEvidenceSource;

class BanxicoFixEvidenceSourceTest {

  private static final BigDecimal FIX = new BigDecimal("17.20");
  // Jueves 26-nov-2026, 18:00 UTC (12:00 en Ciudad de México).
  private static final Clock NOW =
      Clock.fixed(Instant.parse("2026-11-26T18:00:00Z"), ZoneOffset.UTC);

  private final UsdMxnFxRateHistoryProviderPort banxico =
      mock(UsdMxnFxRateHistoryProviderPort.class);
  private final BanxicoFixEvidenceSource source =
      new BanxicoFixEvidenceSource(banxico, "token", NOW);

  @Test
  void weekdayWithFixWasASessionAndWeekdayWithoutFixWasAHoliday() {
    // 2015-05-04..06: Banxico publicó los tres días; el 5 de mayo hubo sesión.
    when(banxico.fetchUsdMxnRates(LocalDate.of(2015, 5, 4), LocalDate.of(2015, 5, 8)))
        .thenReturn(
            Map.of(
                LocalDate.of(2015, 5, 4), FIX,
                LocalDate.of(2015, 5, 5), FIX,
                LocalDate.of(2015, 5, 6), FIX,
                LocalDate.of(2015, 5, 8), FIX));

    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2015, 5, 4), LocalDate.of(2015, 5, 8));

    assertThat(snapshot.observations())
        .filteredOn(o -> o.date().equals(LocalDate.of(2015, 5, 5)))
        .extracting(HolidayObservation::verdict)
        .containsExactly(HolidayVerdict.OPEN);
    assertThat(snapshot.observations())
        .filteredOn(o -> o.date().equals(LocalDate.of(2015, 5, 7)))
        .extracting(HolidayObservation::verdict)
        .containsExactly(HolidayVerdict.CLOSED);
  }

  @Test
  void neverJudgesTodayOrTheFuture() {
    when(banxico.fetchUsdMxnRates(any(), any()))
        .thenReturn(Map.of(LocalDate.of(2026, 11, 24), FIX));

    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2026, 11, 23), LocalDate.of(2027, 12, 31));

    assertThat(snapshot.coveredTo()).isEqualTo(LocalDate.of(2026, 11, 25));
    assertThat(snapshot.observations())
        .extracting(HolidayObservation::date)
        .allMatch(d -> d.isBefore(LocalDate.of(2026, 11, 26)));
  }

  @Test
  void aFailedYearKeepsTheCoverageOfThePreviousOnes() {
    when(banxico.fetchUsdMxnRates(eq(LocalDate.of(2012, 1, 1)), eq(LocalDate.of(2012, 12, 31))))
        .thenReturn(Map.of(LocalDate.of(2012, 1, 2), FIX));
    when(banxico.fetchUsdMxnRates(eq(LocalDate.of(2013, 1, 1)), eq(LocalDate.of(2013, 12, 31))))
        .thenThrow(new IllegalStateException("timeout"));

    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2012, 1, 1), LocalDate.of(2014, 12, 31));

    assertThat(snapshot.coveredTo()).isEqualTo(LocalDate.of(2012, 12, 31));
  }

  @Test
  void aFailureOnTheFirstYearPropagatesSoTheIngestionLogsIt() {
    when(banxico.fetchUsdMxnRates(any(), any())).thenThrow(new IllegalStateException("401"));

    assertThatThrownBy(
            () ->
                source.observe(Market.MX_BMV, LocalDate.of(2012, 1, 1), LocalDate.of(2012, 12, 31)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aYearWithoutAnyFixIsABadResponseNotAYearWithoutSessions() {
    when(banxico.fetchUsdMxnRates(any(), any())).thenReturn(Map.of());

    assertThat(
            source
                .observe(Market.MX_BMV, LocalDate.of(2012, 1, 1), LocalDate.of(2012, 12, 31))
                .coversAnything())
        .isFalse();
  }

  @Test
  void withoutTokenItDoesNotCallBanxico() {
    BanxicoFixEvidenceSource noToken = new BanxicoFixEvidenceSource(banxico, "", NOW);

    assertThat(
            noToken
                .observe(Market.MX_BMV, LocalDate.of(2012, 1, 1), LocalDate.of(2012, 12, 31))
                .coversAnything())
        .isFalse();
    verifyNoInteractions(banxico);
  }
}
