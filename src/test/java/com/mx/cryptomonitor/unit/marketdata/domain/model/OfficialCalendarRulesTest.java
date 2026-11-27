package com.mx.cryptomonitor.unit.marketdata.domain.model;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationValidationException;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarDraft;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarRules;

/** Reglas de captura del calendario oficial (ADR-0043 D4). */
class OfficialCalendarRulesTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);
  private static final String BMV_URL = "https://www.bmv.com.mx/es/mercados/calendario";

  @Test
  void theBmv2027CalendarCapturedFromThePortalIsAccepted() {
    assertThatCode(
            () ->
                OfficialCalendarRules.validateDraft(
                    Market.MX_BMV, 2027, draft(BMV_URL, day("2027-01-01", "Año Nuevo")), TODAY))
        .doesNotThrowAnyException();
  }

  @Test
  void collectsEveryViolationAtOnce() {
    OfficialCalendarDraft bad =
        draft(
            "http://evil.example.com/x",
            day("2026-12-25", "Navidad"),
            day("2027-02-01", "<script>"),
            day("2027-02-01", "Repetido"));

    assertThatThrownBy(() -> OfficialCalendarRules.validateDraft(Market.MX_BMV, 2027, bad, TODAY))
        .isInstanceOfSatisfying(
            CalendarPublicationValidationException.class,
            ex ->
                org.assertj.core.api.Assertions.assertThat(ex.getErrors())
                    .anyMatch(e -> e.startsWith("sourceUrl"))
                    .anyMatch(e -> e.contains("no pertenece a 2027"))
                    .anyMatch(e -> e.contains("repetida"))
                    .anyMatch(e -> e.contains("el nombre admite")));
  }

  @Test
  void aLookalikeHostIsNotTheOfficialSite() {
    assertThatThrownBy(
            () ->
                OfficialCalendarRules.validateDraft(
                    Market.MX_BMV,
                    2027,
                    draft("https://bmv.com.mx.evil.io/x", day("2027-01-01", "Año Nuevo")),
                    TODAY))
        .isInstanceOf(CalendarPublicationValidationException.class);
  }

  @Test
  void theBmvHasNoHalfDays() {
    OfficialCalendarDraft halfDay =
        new OfficialCalendarDraft(
            BMV_URL,
            TODAY,
            null,
            null,
            List.of(
                new OfficialCalendarDraft.Day(
                    LocalDate.of(2027, 12, 24), "Nochebuena", LocalTime.of(13, 0))));

    assertThatThrownBy(
            () -> OfficialCalendarRules.validateDraft(Market.MX_BMV, 2027, halfDay, TODAY))
        .isInstanceOf(CalendarPublicationValidationException.class);
  }

  @Test
  void yearsFarFromTodayGoThroughDayOverridesInstead() {
    assertThatThrownBy(
            () ->
                OfficialCalendarRules.validateDraft(
                    Market.MX_BMV, 2020, draft(BMV_URL, day("2020-01-01", "Año Nuevo")), TODAY))
        .isInstanceOf(CalendarPublicationValidationException.class);
  }

  @Test
  void tooManyDaysIsRejected() {
    List<OfficialCalendarDraft.Day> days = new ArrayList<>();
    for (int i = 0; i < 41; i++) {
      days.add(new OfficialCalendarDraft.Day(LocalDate.of(2027, 1, 1).plusDays(i), "Dia", null));
    }
    OfficialCalendarDraft many = new OfficialCalendarDraft(BMV_URL, TODAY, null, null, days);

    assertThatThrownBy(() -> OfficialCalendarRules.validateDraft(Market.MX_BMV, 2027, many, TODAY))
        .isInstanceOf(CalendarPublicationValidationException.class);
  }

  @Test
  void anOverrideNeedsEvidenceFromTheOfficialSiteAndAWeekday() {
    assertThatCode(
            () ->
                OfficialCalendarRules.validateOverride(
                    Market.MX_BMV,
                    LocalDate.of(2027, 3, 3),
                    HolidayVerdict.CLOSED,
                    null,
                    "Cierre extraordinario",
                    BMV_URL,
                    TODAY))
        .doesNotThrowAnyException();
    assertThatThrownBy(
            () ->
                OfficialCalendarRules.validateOverride(
                    Market.MX_BMV,
                    LocalDate.of(2027, 3, 6),
                    HolidayVerdict.CLOSED,
                    null,
                    "Sábado",
                    BMV_URL,
                    TODAY))
        .isInstanceOf(CalendarPublicationValidationException.class);
  }

  private static OfficialCalendarDraft draft(String url, OfficialCalendarDraft.Day... days) {
    return new OfficialCalendarDraft(url, TODAY, null, "Captura del portal", List.of(days));
  }

  private static OfficialCalendarDraft.Day day(String date, String name) {
    return new OfficialCalendarDraft.Day(LocalDate.parse(date), name, null);
  }
}
