package com.mx.cryptomonitor.unit.marketdata.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.domain.model.BmvHolidayRules;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

/**
 * Calendario de la BMV por reglas (ADR-0040 F4). La referencia son los días hábiles sin FIX de
 * Banxico (SF43718), consultados el 2026-11-20: la BMV opera en días hábiles bancarios.
 */
class BmvHolidayRulesTest {

  // Días entre semana sin FIX de Banxico, 2023-01-01 a 2026-11-20 (consulta real).
  private static final List<String> BANXICO_WEEKDAY_GAPS =
      List.of(
          "2023-02-06",
          "2023-03-20",
          "2023-04-06",
          "2023-04-07",
          "2023-05-01",
          "2023-11-02",
          "2023-11-20",
          "2023-12-12",
          "2023-12-25",
          "2024-01-01",
          "2024-02-05",
          "2024-03-18",
          "2024-03-28",
          "2024-03-29",
          "2024-05-01",
          "2024-09-16",
          "2024-10-01",
          "2024-11-18",
          "2024-12-12",
          "2024-12-25",
          "2025-01-01",
          "2025-02-03",
          "2025-03-17",
          "2025-04-17",
          "2025-04-18",
          "2025-05-01",
          "2025-09-16",
          "2025-11-17",
          "2025-12-12",
          "2025-12-25",
          "2026-01-01",
          "2026-02-02",
          "2026-03-16",
          "2026-04-02",
          "2026-04-03",
          "2026-05-01",
          "2026-09-16",
          "2026-11-02",
          "2026-11-16");

  @Test
  void rulesReproduceEveryBanxicoNonBankingWeekday2023To2026() {
    List<LocalDate> generated =
        Stream.of(2023, 2024, 2025, 2026)
            .flatMap(year -> BmvHolidayRules.holidays(year).keySet().stream())
            .filter(date -> !date.isAfter(LocalDate.of(2026, 11, 20)))
            .toList();

    assertThat(generated)
        .containsExactlyElementsOf(BANXICO_WEEKDAY_GAPS.stream().map(LocalDate::parse).toList());
  }

  @Test
  void year2027MatchesTheMigrationSeed() {
    assertThat(BmvHolidayRules.holidays(2027).keySet())
        .containsExactly(
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2027, 2, 1),
            LocalDate.of(2027, 3, 15),
            LocalDate.of(2027, 3, 25),
            LocalDate.of(2027, 3, 26),
            LocalDate.of(2027, 9, 16),
            LocalDate.of(2027, 11, 2),
            LocalDate.of(2027, 11, 15));
  }

  @Test
  void presidentialTransmissionClosesTheMarketEverySixYears() {
    assertThat(BmvHolidayRules.holidays(2030)).containsKey(LocalDate.of(2030, 10, 1));
    assertThat(BmvHolidayRules.holidays(2027)).doesNotContainKey(LocalDate.of(2027, 10, 1));
  }

  @Test
  void micRoutesToItsCalendar() {
    assertThat(Market.fromMic("XNAS")).isEqualTo(Market.US_EQUITY);
    assertThat(Market.fromMic(" xnys ")).isEqualTo(Market.US_EQUITY);
    assertThat(Market.fromMic("ARCX")).isEqualTo(Market.US_EQUITY);
    assertThat(Market.fromMic("XMEX")).isEqualTo(Market.MX_BMV);
    assertThat(Market.fromMic("XLON")).isNull();
    assertThat(Market.fromMic(null)).isNull();
  }
}
