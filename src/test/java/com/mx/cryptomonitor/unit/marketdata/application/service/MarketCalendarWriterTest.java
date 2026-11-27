package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarChangedEvent;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.CalendarChange;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.SourceReport;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayObservationEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

/** Aplicación del calendario conciliado a market_holiday (ADR-0042 D2/D4). */
class MarketCalendarWriterTest {

  private static final Clock NOW =
      Clock.fixed(Instant.parse("2026-11-26T18:00:00Z"), ZoneOffset.UTC);
  private static final LocalDate FROM = LocalDate.of(2015, 5, 1);
  private static final LocalDate TO = LocalDate.of(2015, 5, 8);

  private final MarketHolidayObservationRepository observations =
      mock(MarketHolidayObservationRepository.class);
  private final MarketHolidayRepository holidays = mock(MarketHolidayRepository.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final MarketCalendarWriter writer =
      new MarketCalendarWriter(observations, holidays, events, NOW);

  @Test
  void aChangeIsAnnouncedWithTheTouchedDaysAndNoChangeAnnouncesNothing() {
    givenEvidence(
        obs("2015-05-05", HolidaySource.FMP, HolidayVerdict.CLOSED),
        obs("2015-05-05", HolidaySource.BANXICO_FIX, HolidayVerdict.OPEN),
        obs("2015-05-01", HolidaySource.BMV_RULES, HolidayVerdict.CLOSED),
        obs("2015-05-01", HolidaySource.BANXICO_FIX, HolidayVerdict.CLOSED));
    givenCurrent(row("2015-05-05", "FMP"));

    writer.apply(Market.MX_BMV, FROM, TO, List.of());

    verify(events)
        .publishEvent(
            new MarketCalendarChangedEvent(
                Market.MX_BMV, Set.of(LocalDate.of(2015, 5, 1), LocalDate.of(2015, 5, 5))));

    org.mockito.Mockito.reset(events);
    givenEvidence();
    givenCurrent();
    writer.apply(Market.MX_BMV, FROM, TO, List.of());
    org.mockito.Mockito.verifyNoInteractions(events);
  }

  @Test
  void eachSourceReplacesOnlyWhatItCovered() {
    givenEvidence();
    givenCurrent();

    writer.apply(
        Market.MX_BMV,
        FROM,
        TO,
        List.of(
            new SourceReport(
                HolidaySource.FMP,
                FROM,
                TO,
                List.of(
                    HolidayObservation.closed(
                        Market.MX_BMV,
                        LocalDate.of(2015, 5, 5),
                        HolidaySource.FMP,
                        "Cinco de Mayo"),
                    // Fuera de lo cubierto: se ignora.
                    HolidayObservation.closed(
                        Market.MX_BMV, LocalDate.of(2015, 6, 1), HolidaySource.FMP, "x")))));

    verify(observations).deleteCovered("MX_BMV", HolidaySource.FMP, FROM, TO);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<MarketHolidayObservationEntity>> saved =
        ArgumentCaptor.forClass(List.class);
    verify(observations).saveAll(saved.capture());
    assertThat(saved.getValue())
        .extracting(MarketHolidayObservationEntity::getHolidayDate)
        .containsExactly(LocalDate.of(2015, 5, 5));
  }

  @Test
  void banxicoVetoRemovesFmpsFalseHolidayAndRulesWithBanxicoAddTheRealOne() {
    givenEvidence(
        obs("2015-05-05", HolidaySource.FMP, HolidayVerdict.CLOSED),
        obs("2015-05-05", HolidaySource.BANXICO_FIX, HolidayVerdict.OPEN),
        obs("2015-05-01", HolidaySource.BMV_RULES, HolidayVerdict.CLOSED),
        obs("2015-05-01", HolidaySource.BANXICO_FIX, HolidayVerdict.CLOSED));
    MarketHolidayEntity falseHoliday = row("2015-05-05", "FMP");
    givenCurrent(falseHoliday);

    CalendarChange change = writer.apply(Market.MX_BMV, FROM, TO, List.of());

    assertThat(change.added()).isEqualTo(1);
    assertThat(change.removed()).isEqualTo(1);
    assertThat(change.dissent()).containsOnlyKeys(LocalDate.of(2015, 5, 5));
    verify(holidays).deleteAll(List.of(falseHoliday));
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<MarketHolidayEntity>> saved = ArgumentCaptor.forClass(List.class);
    verify(holidays).saveAll(saved.capture());
    MarketHolidayEntity mayDay = saved.getValue().get(0);
    assertThat(mayDay.getHolidayDate()).isEqualTo(LocalDate.of(2015, 5, 1));
    assertThat(mayDay.getStatus()).isEqualTo("CONFIRMED");
    assertThat(mayDay.getSources()).isEqualTo("BMV_RULES,BANXICO_FIX");
  }

  @Test
  void anExistingRowIsOnlyRewrittenWhenSomethingChanged() {
    givenEvidence(
        obs("2015-05-01", HolidaySource.SEED, HolidayVerdict.CLOSED),
        obs("2015-05-01", HolidaySource.BMV_RULES, HolidayVerdict.CLOSED));
    MarketHolidayEntity seeded = row("2015-05-01", "SEED");
    givenCurrent(seeded);

    CalendarChange change = writer.apply(Market.MX_BMV, FROM, TO, List.of());

    assertThat(change.updated()).isEqualTo(1);
    assertThat(seeded.getSources()).isEqualTo("SEED,BMV_RULES");
    assertThat(seeded.getStatus()).isEqualTo("CONFIRMED");

    CalendarChange again = writer.apply(Market.MX_BMV, FROM, TO, List.of());
    assertThat(again.isEmpty()).isTrue();
  }

  private void givenEvidence(MarketHolidayObservationEntity... rows) {
    when(observations.findByMarketAndHolidayDateBetween(anyString(), eq(FROM), eq(TO)))
        .thenReturn(List.of(rows));
  }

  private void givenCurrent(MarketHolidayEntity... rows) {
    when(holidays.findByMarketAndHolidayDateBetween(anyString(), eq(FROM), eq(TO)))
        .thenReturn(List.of(rows));
  }

  private static MarketHolidayObservationEntity obs(
      String date, HolidaySource source, HolidayVerdict verdict) {
    return MarketHolidayObservationEntity.builder()
        .market("MX_BMV")
        .holidayDate(LocalDate.parse(date))
        .source(source)
        .verdict(verdict)
        .name(verdict.closes() ? "Dia del Trabajo" : null)
        .observedAt(NOW.instant())
        .build();
  }

  private static MarketHolidayEntity row(String date, String sources) {
    return MarketHolidayEntity.builder()
        .market("MX_BMV")
        .holidayDate(LocalDate.parse(date))
        .name("Dia del Trabajo")
        .status("CONFIRMED")
        .sources(sources)
        .build();
  }
}
