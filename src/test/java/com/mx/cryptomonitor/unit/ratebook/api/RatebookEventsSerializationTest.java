package com.mx.cryptomonitor.unit.ratebook.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.ratebook.api.RateAppliedEvent;
import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.api.RatebookPublishedEvent;
import com.mx.cryptomonitor.ratebook.api.RatebookWithdrawnEvent;

import tools.jackson.databind.json.JsonMapper;

/**
 * Los eventos del tarifario se guardan en el outbox como JSON y, más adelante, se publicarán en
 * Kafka o RabbitMQ con el mismo formato (ADR-0047 D0, Regla 3). Ida y vuelta sin pérdida.
 */
class RatebookEventsSerializationTest {

  private final JsonMapper json = JsonMapper.builder().build();

  @Test
  void aPublishedEventSurvivesTheRoundTrip() {
    RatebookPublishedEvent event =
        new RatebookPublishedEvent(
            UUID.randomUUID(),
            Instant.parse("2026-11-29T18:00:00Z"),
            RatebookPublishedEvent.CURRENT_SCHEMA_VERSION,
            UUID.randomUUID(),
            RatebookKind.BROKER_FEES,
            "GBM",
            2,
            UUID.randomUUID());

    assertThat(json.readValue(json.writeValueAsString(event), RatebookPublishedEvent.class))
        .isEqualTo(event);
  }

  @Test
  void aWithdrawnEventSurvivesTheRoundTrip() {
    RatebookWithdrawnEvent event =
        new RatebookWithdrawnEvent(
            UUID.randomUUID(),
            Instant.parse("2026-11-29T18:00:00Z"),
            RatebookWithdrawnEvent.CURRENT_SCHEMA_VERSION,
            UUID.randomUUID(),
            RatebookKind.TAX_RULES,
            "MX",
            1);

    assertThat(json.readValue(json.writeValueAsString(event), RatebookWithdrawnEvent.class))
        .isEqualTo(event);
  }

  @Test
  void aRateAppliedEventSurvivesTheRoundTripWithItsDates() {
    RateAppliedEvent event =
        new RateAppliedEvent(
            UUID.randomUUID(),
            Instant.parse("2026-11-29T18:00:00.123456Z"),
            RateAppliedEvent.CURRENT_SCHEMA_VERSION,
            UUID.randomUUID(),
            "TAX:VAT_ON_BROKERAGE:GENERAL:ANY:ANY",
            LocalDate.of(2026, 11, 27));

    String serialized = json.writeValueAsString(event);

    // Fechas como texto ISO, legibles por cualquier consumidor externo.
    assertThat(serialized).contains("\"appliedOn\":\"2026-11-27\"");
    assertThat(json.readValue(serialized, RateAppliedEvent.class)).isEqualTo(event);
  }
}
