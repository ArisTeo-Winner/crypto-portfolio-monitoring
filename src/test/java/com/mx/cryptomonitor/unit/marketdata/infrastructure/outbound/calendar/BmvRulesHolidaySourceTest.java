package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.calendar.BmvRulesHolidaySource;

class BmvRulesHolidaySourceTest {

  private final BmvRulesHolidaySource source = new BmvRulesHolidaySource();

  @Test
  void coversOnlyFrom2006BecauseEarlierHolidaysWereNotMovedToMondays() {
    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2004, 1, 1), LocalDate.of(2006, 12, 31));

    assertThat(snapshot.coveredFrom()).isEqualTo(LocalDate.of(2006, 1, 1));
    assertThat(snapshot.observations())
        .extracting(HolidayObservation::date)
        .allMatch(d -> d.getYear() == 2006);
  }

  @Test
  void observationsStayInsideTheRequestedRange() {
    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));

    assertThat(snapshot.observations())
        .extracting(HolidayObservation::date)
        .containsExactly(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 16));
  }

  @Test
  void theUsMarketIsNotItsBusiness() {
    assertThat(source.supports(Market.US_EQUITY)).isFalse();
    assertThat(
            source
                .observe(Market.US_EQUITY, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
                .coversAnything())
        .isFalse();
  }
}
