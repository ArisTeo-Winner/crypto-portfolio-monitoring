package com.mx.cryptomonitor.unit.marketdata.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationStateException;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarPublicationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarDraft;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarStatus;

/** Ciclo de vida de una publicación (ADR-0043 D1/D4). */
class MarketCalendarPublicationEntityTest {

  private static final UUID ADMIN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-12-03T16:00:00Z");

  @Test
  void aDraftCanBeRevisedAndPublishedButNotRevisedAfterwards() {
    MarketCalendarPublicationEntity p = draft();
    p.reviseDraft(captured("2027-01-01", "2027-02-01"));
    assertThat(p.getDays()).hasSize(2);

    p.publish(ADMIN, NOW, null);

    assertThat(p.getStatus()).isEqualTo(OfficialCalendarStatus.PUBLISHED);
    assertThatThrownBy(() -> p.reviseDraft(captured("2027-01-01")))
        .isInstanceOf(CalendarPublicationStateException.class);
  }

  @Test
  void onlyAPublishedVersionCanBeSupersededOrWithdrawn() {
    MarketCalendarPublicationEntity p = draft();

    assertThatThrownBy(() -> p.withdraw(ADMIN, NOW, "x"))
        .isInstanceOf(CalendarPublicationStateException.class);
    assertThatThrownBy(() -> p.supersede(ADMIN, NOW))
        .isInstanceOf(CalendarPublicationStateException.class);

    p.publish(ADMIN, NOW, null);
    p.withdraw(ADMIN, NOW, "La BMV corrigió su calendario");

    assertThat(p.getStatus()).isEqualTo(OfficialCalendarStatus.WITHDRAWN);
    assertThat(p.getCloseReason()).isEqualTo("La BMV corrigió su calendario");
  }

  @Test
  void aPublishedVersionCannotBeDiscarded() {
    MarketCalendarPublicationEntity p = draft();
    p.publish(ADMIN, NOW, null);

    assertThatThrownBy(() -> p.discard(ADMIN, NOW))
        .isInstanceOf(CalendarPublicationStateException.class);
  }

  private static MarketCalendarPublicationEntity draft() {
    return MarketCalendarPublicationEntity.draft(
        Market.MX_BMV, 2027, 1, captured("2027-01-01"), ADMIN, NOW, "key-12345678");
  }

  private static OfficialCalendarDraft captured(String... dates) {
    return new OfficialCalendarDraft(
        "https://www.bmv.com.mx/x",
        LocalDate.of(2026, 12, 3),
        null,
        null,
        java.util.Arrays.stream(dates)
            .map(d -> new OfficialCalendarDraft.Day(LocalDate.parse(d), "Festivo", null))
            .toList());
  }
}
