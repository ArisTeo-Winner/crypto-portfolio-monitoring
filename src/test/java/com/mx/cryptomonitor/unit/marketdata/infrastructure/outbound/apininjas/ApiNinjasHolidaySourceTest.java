package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.apininjas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.apininjas.ApiNinjasHolidaySource;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/**
 * API Ninjas como testigo de la BMV (ADR-0042 F4). Las filas oficiales y bancarias son las de la
 * respuesta real de 2026 (oficiales + bancarios = los 11 días del portal de la BMV); la observancia
 * del 5 de mayo se agrega para comprobar que los demás tipos se descartan.
 */
class ApiNinjasHolidaySourceTest {

  private static final Clock NOW =
      Clock.fixed(Instant.parse("2026-11-26T18:00:00Z"), ZoneOffset.UTC);
  private static final String MX_2026 =
      """
      [
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-01-01","day":"Thursday","name":"New Year's Day","type":"PUBLIC_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-02-02","day":"Monday","name":"Constitution Day","type":"PUBLIC_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-03-16","day":"Monday","name":"Benito Juárez's Birthday Memorial","type":"PUBLIC_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-04-02","day":"Thursday","name":"Maundy Thursday","type":"BANK_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-04-03","day":"Friday","name":"Good Friday","type":"BANK_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-05-01","day":"Friday","name":"Labor Day","type":"PUBLIC_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-05-05","day":"Tuesday","name":"Battle of Puebla","type":"OBSERVANCE"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-09-16","day":"Wednesday","name":"Independence Day","type":"PUBLIC_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-11-02","day":"Monday","name":"All Souls' Day","type":"BANK_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-11-16","day":"Monday","name":"Revolution Day Memorial","type":"PUBLIC_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-12-12","day":"Saturday","name":"Day of the Virgin of Guadalupe","type":"BANK_HOLIDAY"},
        {"country":"Mexico","iso":"MX","year":2026,"date":"2026-12-25","day":"Friday","name":"Christmas Day","type":"PUBLIC_HOLIDAY"}
      ]
      """;

  private MockWebServer server;
  private ApiNinjasHolidaySource source;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    source =
        new ApiNinjasHolidaySource(
            WebClient.builder(), server.url("/").toString(), "demo-key", NOW);
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void publicPlusBankHolidaysOnWeekdaysAreTheBmvClosuresOf2026() throws Exception {
    server.enqueue(json(MX_2026));

    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2025, 11, 26), LocalDate.of(2028, 12, 31));

    // 11 del portal menos el 12-dic, que cae en sábado; el 5 de mayo (observancia) no cuenta.
    assertThat(snapshot.observations())
        .extracting(HolidayObservation::date)
        .containsExactly(
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 2, 2),
            LocalDate.of(2026, 3, 16),
            LocalDate.of(2026, 4, 2),
            LocalDate.of(2026, 4, 3),
            LocalDate.of(2026, 5, 1),
            LocalDate.of(2026, 9, 16),
            LocalDate.of(2026, 11, 2),
            LocalDate.of(2026, 11, 16),
            LocalDate.of(2026, 12, 25));
    assertThat(snapshot.observations()).allMatch(o -> o.verdict() == HolidayVerdict.CLOSED);
    assertThat(snapshot.coveredFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(snapshot.coveredTo()).isEqualTo(LocalDate.of(2026, 12, 31));

    RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
    assertThat(request.getRequestUrl().queryParameter("country")).isEqualTo("MX");
    assertThat(request.getRequestUrl().queryParameter("type")).isNull();
    assertThat(request.getHeader("X-Api-Key")).isEqualTo("demo-key");
    assertThat(request.getRequestUrl().toString()).doesNotContain("demo-key");
  }

  @Test
  void otherYearsAreOutsideTheFreePlanSoItDoesNotCall() {
    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2006, 1, 1), LocalDate.of(2025, 12, 31));

    assertThat(snapshot.coversAnything()).isFalse();
    assertThat(server.getRequestCount()).isZero();
  }

  @Test
  void theUsMarketIsNotACountryCalendarMatch() {
    assertThat(source.supports(Market.US_EQUITY)).isFalse();
  }

  @Test
  void aRejectedKeyFailsSoTheIngestionKeepsThePreviousEvidence() {
    server.enqueue(new MockResponse().setResponseCode(403));

    assertThatThrownBy(
            () ->
                source.observe(Market.MX_BMV, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)))
        .isInstanceOf(RuntimeException.class);
  }

  private static MockResponse json(String body) {
    return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
  }
}
