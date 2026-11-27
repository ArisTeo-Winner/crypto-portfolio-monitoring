package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.fmp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.fmp.FmpHolidayCalendarSource;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/** Contrato de FMP holidays-by-exchange verificado en vivo el 2026-11-26 (ADR-0042 D1). */
class FmpHolidayCalendarSourceTest {

  private MockWebServer server;
  private FmpHolidayCalendarSource source;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    String baseUrl = server.url("/").toString().replaceAll("/$", "");
    source = new FmpHolidayCalendarSource(WebClient.builder(), baseUrl, "demo-key");
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void asksFromTheDayBeforeBecauseFmpExcludesTheFromDayAndUsesItsOwnExchangeCode()
      throws Exception {
    server.enqueue(json("[]"));

    source.observe(Market.MX_BMV, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

    RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
    assertThat(request.getRequestUrl().queryParameter("exchange")).isEqualTo("MEX");
    assertThat(request.getRequestUrl().queryParameter("from")).isEqualTo("2025-12-31");
    assertThat(request.getRequestUrl().queryParameter("to")).isEqualTo("2026-12-31");
  }

  @Test
  void mexRowsBecomeClosuresTrimmedToTheRangeWithoutWeekends() {
    server.enqueue(
        json(
            """
            [
              {"exchange":"MEX","date":"2025-12-31","name":"Day before","isClosed":true,
               "adjOpenTime":null,"adjCloseTime":null},
              {"exchange":"MEX","date":"2026-01-01","name":"New Year's Day","isClosed":true,
               "adjOpenTime":null,"adjCloseTime":null},
              {"exchange":"MEX","date":"2026-12-12","name":"Bank Holiday","isClosed":true,
               "adjOpenTime":null,"adjCloseTime":null}
            ]
            """));

    HolidaySnapshot snapshot =
        source.observe(Market.MX_BMV, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

    assertThat(snapshot.coveredFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(snapshot.coveredTo()).isEqualTo(LocalDate.of(2026, 12, 31));
    assertThat(snapshot.observations())
        .containsExactly(
            HolidayObservation.closed(
                Market.MX_BMV, LocalDate.of(2026, 1, 1), HolidaySource.FMP, "New Year's Day"));
  }

  @Test
  void nyseHalfDayAndFullClosureAreBothRecognized() {
    server.enqueue(
        json(
            """
            [
              {"exchange":"NYSE","date":"2026-12-25","name":"Christmas","isClosed":true,
               "adjOpenTime":null,"adjCloseTime":null},
              {"exchange":"NYSE","date":"2026-12-24","name":"Christmas Eve (early close)",
               "isClosed":null,"adjOpenTime":null,"adjCloseTime":"13:00","isFullyClosed":false}
            ]
            """));

    HolidaySnapshot snapshot =
        source.observe(Market.US_EQUITY, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));

    assertThat(snapshot.observations())
        .extracting(
            HolidayObservation::date, HolidayObservation::verdict, HolidayObservation::earlyClose)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(
                LocalDate.of(2026, 12, 25), HolidayVerdict.CLOSED, null),
            org.assertj.core.groups.Tuple.tuple(
                LocalDate.of(2026, 12, 24), HolidayVerdict.EARLY_CLOSE, LocalTime.of(13, 0)));
  }

  @Test
  void withoutKeyNothingIsCoveredAndNoCallIsMade() {
    FmpHolidayCalendarSource noKey =
        new FmpHolidayCalendarSource(WebClient.builder(), server.url("/").toString(), "");

    HolidaySnapshot snapshot =
        noKey.observe(Market.MX_BMV, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

    assertThat(snapshot.coversAnything()).isFalse();
    assertThat(server.getRequestCount()).isZero();
  }

  @Test
  void rejectedKeyFailsSoTheIngestionKeepsWhatFmpSaidBefore() {
    server.enqueue(new MockResponse().setResponseCode(401));

    assertThatThrownBy(
            () ->
                source.observe(Market.MX_BMV, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)))
        .isInstanceOf(RuntimeException.class);
  }

  private static MockResponse json(String body) {
    return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
  }
}
