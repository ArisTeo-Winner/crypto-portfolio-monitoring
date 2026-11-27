package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.finnhub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.finnhub.FinnhubHolidayAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/** Finnhub como testigo de la conciliación de EUA (ADR-0042 F4). */
class FinnhubHolidayAdapterTest {

  private static final String BODY =
      """
      {"exchange":"US","timezone":"America/New_York","data":[
        {"eventName":"Thanksgiving Day","atDate":"2026-11-26","tradingHour":"","postMarket":""},
        {"eventName":"Thanksgiving Early Close","atDate":"2026-11-27",
         "tradingHour":"09:30-13:00","postMarket":"13:00-17:00"},
        {"eventName":"Christmas","atDate":"2027-12-24","tradingHour":""}
      ]}
      """;

  private MockWebServer server;
  private FinnhubHolidayAdapter adapter;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    String baseUrl = server.url("/").toString().replaceAll("/$", "");
    adapter = new FinnhubHolidayAdapter(WebClient.builder().build(), baseUrl, "t");
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void fullClosureAndHalfDayBecomeObservations() {
    server.enqueue(jsonOk(BODY));

    HolidaySnapshot snapshot =
        adapter.observe(Market.US_EQUITY, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

    assertThat(snapshot.observations())
        .extracting(
            HolidayObservation::date, HolidayObservation::verdict, HolidayObservation::earlyClose)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                LocalDate.of(2026, 11, 26), HolidayVerdict.CLOSED, null),
            org.assertj.core.groups.Tuple.tuple(
                LocalDate.of(2026, 11, 27), HolidayVerdict.EARLY_CLOSE, LocalTime.of(13, 0)));
    assertThat(snapshot.observations()).allMatch(o -> o.source() == HolidaySource.FINNHUB);
  }

  @Test
  void itOnlyAnswersForTheWindowItPublishes() {
    server.enqueue(jsonOk(BODY));

    HolidaySnapshot snapshot =
        adapter.observe(Market.US_EQUITY, LocalDate.of(2006, 1, 1), LocalDate.of(2028, 12, 31));

    // No dijo nada de 2006–2025 ni de 2028: no debe borrar lo que había dicho de esos años.
    assertThat(snapshot.coveredFrom()).isEqualTo(LocalDate.of(2026, 11, 26));
    assertThat(snapshot.coveredTo()).isEqualTo(LocalDate.of(2027, 12, 24));
  }

  @Test
  void aRejectedTokenFailsSoTheIngestionKeepsThePreviousEvidence() {
    server.enqueue(new MockResponse().setResponseCode(401));

    assertThatThrownBy(
            () ->
                adapter.observe(
                    Market.US_EQUITY, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void withoutTokenOrForTheBmvItCoversNothing() {
    FinnhubHolidayAdapter noToken =
        new FinnhubHolidayAdapter(WebClient.builder().build(), "https://finnhub.io/api/v1", "");

    assertThat(
            noToken
                .observe(Market.US_EQUITY, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
                .coversAnything())
        .isFalse();
    assertThat(adapter.supports(Market.MX_BMV)).isFalse();
  }

  private MockResponse jsonOk(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body);
  }
}
