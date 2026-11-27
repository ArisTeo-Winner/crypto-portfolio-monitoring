package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.massive;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.configuration.MassiveProperties;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.massive.MassiveUpcomingHolidayAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/** Massive como testigo de los próximos festivos de EUA (ADR-0042 F4). */
class MassiveUpcomingHolidayAdapterTest {

  private static final Clock NOW =
      Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), ZoneOffset.UTC);

  private MockWebServer server;
  private MassiveUpcomingHolidayAdapter adapter;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    MassiveProperties props = new MassiveProperties();
    props.setBaseUrl(server.url("/").toString().replaceAll("/$", ""));
    props.setApiKey("k");
    adapter = new MassiveUpcomingHolidayAdapter(WebClient.builder().build(), props, NOW);
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void fullClosureAndHalfDayDedupingNasdaqAndOnlyFromTodayOn() {
    server.enqueue(
        jsonOk(
            """
            [
              {"date":"2026-11-26","exchange":"NYSE","name":"Thanksgiving","status":"closed"},
              {"date":"2026-11-26","exchange":"NASDAQ","name":"Thanksgiving","status":"closed"},
              {"date":"2026-11-27","exchange":"NYSE","name":"Thanksgiving",
               "open":"2026-11-27T14:30:00.000Z","close":"2026-11-27T18:00:00.000Z","status":"early-close"}
            ]
            """));

    HolidaySnapshot snapshot =
        adapter.observe(Market.US_EQUITY, LocalDate.of(2006, 1, 1), LocalDate.of(2028, 12, 31));

    assertThat(snapshot.coveredFrom()).isEqualTo(LocalDate.of(2026, 11, 20));
    assertThat(snapshot.coveredTo()).isEqualTo(LocalDate.of(2026, 11, 27));
    assertThat(snapshot.observations())
        .extracting(
            HolidayObservation::date, HolidayObservation::verdict, HolidayObservation::earlyClose)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                LocalDate.of(2026, 11, 26), HolidayVerdict.CLOSED, null),
            org.assertj.core.groups.Tuple.tuple(
                LocalDate.of(2026, 11, 27), HolidayVerdict.EARLY_CLOSE, LocalTime.of(13, 0)));
  }

  @Test
  void withoutApiKeyItCoversNothing() {
    MassiveProperties noKey = new MassiveProperties();
    noKey.setBaseUrl("http://localhost");
    noKey.setApiKey("");
    MassiveUpcomingHolidayAdapter unconfigured =
        new MassiveUpcomingHolidayAdapter(WebClient.builder().build(), noKey, NOW);

    assertThat(
            unconfigured
                .observe(Market.US_EQUITY, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
                .coversAnything())
        .isFalse();
  }

  private MockResponse jsonOk(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body);
  }
}
