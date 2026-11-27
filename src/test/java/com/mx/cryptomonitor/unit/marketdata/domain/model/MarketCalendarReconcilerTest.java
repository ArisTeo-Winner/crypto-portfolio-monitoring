package com.mx.cryptomonitor.unit.marketdata.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayResolution;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarReconciler;
import com.mx.cryptomonitor.marketdata.domain.model.ResolutionStatus;

/** Política de conciliación R1–R6 (ADR-0042 D3), con los casos reales verificados en el ADR. */
class MarketCalendarReconcilerTest {

  private static final Market MX = Market.MX_BMV;
  private static final Market US = Market.US_EQUITY;

  @Test
  void r1ManualOverrideOpensADayEveryoneElseCallsClosed() {
    LocalDate day = LocalDate.of(2026, 11, 2);

    HolidayResolution r =
        resolve(
            true,
            closed(day, HolidaySource.BMV_RULES),
            closed(day, HolidaySource.FMP),
            HolidayObservation.open(MX, day, HolidaySource.MANUAL));

    assertThat(r.status()).isEqualTo(ResolutionStatus.OVERRIDE);
    assertThat(r.applies()).isFalse();
    assertThat(r.dissenters())
        .containsExactlyInAnyOrder(HolidaySource.BMV_RULES, HolidaySource.FMP);
  }

  @Test
  void r1ManualOverrideClosesAnExtraordinaryDay() {
    LocalDate day = LocalDate.of(2027, 3, 3);

    HolidayResolution r =
        resolve(false, HolidayObservation.closed(MX, day, HolidaySource.MANUAL, "Cierre BMV"));

    assertThat(r.applies()).isTrue();
    assertThat(r.status()).isEqualTo(ResolutionStatus.OVERRIDE);
    assertThat(r.name()).isEqualTo("Cierre BMV");
  }

  @Test
  void r2BanxicoPublishedFixOnFmpsFalseHolidayOfMay2015() {
    LocalDate day = LocalDate.of(2015, 5, 5);

    HolidayResolution r =
        resolve(
            true,
            HolidayObservation.closed(MX, day, HolidaySource.FMP, "Cinco de Mayo"),
            HolidayObservation.open(MX, day, HolidaySource.BANXICO_FIX));

    assertThat(r.applies()).isFalse();
    assertThat(r.status()).isEqualTo(ResolutionStatus.SESSION);
    assertThat(r.sources()).containsExactly(HolidaySource.BANXICO_FIX);
    assertThat(r.dissenters()).containsExactly(HolidaySource.FMP);
  }

  @Test
  void r2WhatHappenedBeatsTheOfficialPlan() {
    LocalDate day = LocalDate.of(2026, 3, 16);

    HolidayResolution r =
        resolve(
            true,
            closed(day, HolidaySource.BMV_OFFICIAL),
            HolidayObservation.open(MX, day, HolidaySource.BANXICO_FIX));

    assertThat(r.applies()).isFalse();
    assertThat(r.dissenters()).containsExactly(HolidaySource.BMV_OFFICIAL);
  }

  @Test
  void r2BanxicoSaysNothingAboutFutureDays() {
    LocalDate day = LocalDate.of(2027, 2, 1);

    HolidayResolution r =
        resolve(
            false,
            closed(day, HolidaySource.BMV_RULES),
            HolidayObservation.open(MX, day, HolidaySource.BANXICO_FIX));

    assertThat(r.applies()).isTrue();
    assertThat(r.status()).isEqualTo(ResolutionStatus.PROVISIONAL);
  }

  @Test
  void r3OfficialCalendarOpensADayAnotherProviderListed() {
    LocalDate day = LocalDate.of(2027, 5, 5);

    HolidayResolution r =
        resolve(
            false,
            closed(day, HolidaySource.FMP),
            HolidayObservation.open(MX, day, HolidaySource.BMV_OFFICIAL));

    assertThat(r.applies()).isFalse();
    assertThat(r.status()).isEqualTo(ResolutionStatus.SESSION);
    assertThat(r.dissenters()).containsExactly(HolidaySource.FMP);
  }

  @Test
  void r3OfficialCalendarConfirmsAClosureEvenAlone() {
    LocalDate day = LocalDate.of(2027, 11, 2);

    HolidayResolution r =
        resolve(
            false,
            HolidayObservation.closed(MX, day, HolidaySource.BMV_OFFICIAL, "Dia de Muertos"));

    assertThat(r.applies()).isTrue();
    assertThat(r.status()).isEqualTo(ResolutionStatus.CONFIRMED);
  }

  @Test
  void r4TwoIndependentWitnessesConfirmAndTheSpanishNameWins() {
    LocalDate day = LocalDate.of(2026, 11, 2);

    HolidayResolution r =
        resolve(
            false,
            HolidayObservation.closed(MX, day, HolidaySource.FMP, "All Souls' Day"),
            HolidayObservation.closed(MX, day, HolidaySource.BMV_RULES, "Dia de Muertos"));

    assertThat(r.status()).isEqualTo(ResolutionStatus.CONFIRMED);
    assertThat(r.name()).isEqualTo("Dia de Muertos");
    assertThat(r.sources()).containsExactlyInAnyOrder(HolidaySource.FMP, HolidaySource.BMV_RULES);
  }

  @Test
  void r4RulesAndBanxicoConfirmTheHolidaysFmpMissedIn2013() {
    LocalDate day = LocalDate.of(2013, 2, 4);

    HolidayResolution r =
        resolve(true, closed(day, HolidaySource.BMV_RULES), closed(day, HolidaySource.BANXICO_FIX));

    assertThat(r.status()).isEqualTo(ResolutionStatus.CONFIRMED);
    assertThat(r.applies()).isTrue();
  }

  @Test
  void r5BanxicoAloneCatchesTheDecember2006TransmissionTheRulesDoNotKnow() {
    LocalDate day = LocalDate.of(2006, 12, 1);

    HolidayResolution r = resolve(true, closed(day, HolidaySource.BANXICO_FIX));

    assertThat(r.status()).isEqualTo(ResolutionStatus.PROVISIONAL);
    assertThat(r.applies()).isTrue();
  }

  @Test
  void r5AbsenceInAProviderIsNotAContradiction() {
    LocalDate day = LocalDate.of(2027, 4, 1);

    HolidayResolution r = resolve(false, closed(day, HolidaySource.BMV_RULES));

    assertThat(r.status()).isEqualTo(ResolutionStatus.PROVISIONAL);
    assertThat(r.dissenters()).isEmpty();
  }

  @Test
  void r6FullClosureAgainstHalfDayIsDisputedAndNotApplied() {
    LocalDate day = LocalDate.of(2027, 11, 26);

    HolidayResolution r =
        resolve(
            false,
            new HolidayObservation(US, day, HolidaySource.FMP, HolidayVerdict.CLOSED, null, "X"),
            new HolidayObservation(
                US, day, HolidaySource.SEED, HolidayVerdict.EARLY_CLOSE, LocalTime.of(13, 0), "Y"));

    assertThat(r.status()).isEqualTo(ResolutionStatus.DISPUTED);
    assertThat(r.applies()).isFalse();
    assertThat(r.dissenters()).containsExactlyInAnyOrder(HolidaySource.FMP, HolidaySource.SEED);
  }

  @Test
  void halfDayTakesTheEarliestCloseAmongAgreeingSources() {
    LocalDate day = LocalDate.of(2026, 11, 27);

    HolidayResolution r =
        resolve(
            false,
            new HolidayObservation(
                US, day, HolidaySource.FMP, HolidayVerdict.EARLY_CLOSE, LocalTime.of(13, 0), "A"),
            new HolidayObservation(
                US, day, HolidaySource.SEED, HolidayVerdict.EARLY_CLOSE, LocalTime.of(12, 0), "B"));

    assertThat(r.verdict()).isEqualTo(HolidayVerdict.EARLY_CLOSE);
    assertThat(r.earlyClose()).isEqualTo(LocalTime.of(12, 0));
    assertThat(r.status()).isEqualTo(ResolutionStatus.CONFIRMED);
  }

  @Test
  void noEvidenceIsARegularSession() {
    HolidayResolution r = MarketCalendarReconciler.resolve(List.of(), true);

    assertThat(r.status()).isEqualTo(ResolutionStatus.SESSION);
    assertThat(r.applies()).isFalse();
  }

  private static HolidayResolution resolve(boolean pastDay, HolidayObservation... evidence) {
    return MarketCalendarReconciler.resolve(List.of(evidence), pastDay);
  }

  private static HolidayObservation closed(LocalDate day, HolidaySource source) {
    return HolidayObservation.closed(MX, day, source, source.name());
  }
}
