package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort.ListingLookup;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort.ListingState;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderUpstreamException;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.massive.MassiveTickerReferenceAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/** Referencia de tickers de Massive (ADR-0040 F1). Respuestas tomadas de la API real con SYNT. */
class MassiveTickerReferenceAdapterTest {

  private MockWebServer server;
  private MassiveTickerReferenceAdapter adapter;

  @BeforeEach
  void start() throws Exception {
    server = new MockWebServer();
    server.start();
    adapter =
        new MassiveTickerReferenceAdapter(
            WebClient.builder().build(), server.url("/").toString(), "demo-key");
  }

  @AfterEach
  void stop() throws Exception {
    server.shutdown();
  }

  @Test
  void activeTickerIsActiveWithASingleRequest() throws Exception {
    json(200, "{\"status\":\"OK\",\"results\":{\"ticker\":\"AAPL\",\"active\":true}}");

    assertThat(adapter.lookup("aapl")).isEqualTo(ListingLookup.active());

    RecordedRequest request = server.takeRequest();
    assertThat(request.getPath()).startsWith("/v3/reference/tickers/AAPL?apiKey=");
    assertThat(server.getRequestCount()).isEqualTo(1);
  }

  @Test
  void delistedTickerCarriesItsDelistingDateInNewYorkTime() throws Exception {
    json(404, "{\"status\":\"NOT_FOUND\",\"message\":\"Ticker not found.\"}");
    json(
        200,
        """
        {"status":"OK","results":[{"ticker":"SYNT","name":"Syntel Inc","market":"stocks",
         "primary_exchange":"XNAS","type":"CS","active":false,
         "delisted_utc":"2018-10-10T04:00:00Z"}]}
        """);

    ListingLookup lookup = adapter.lookup("SYNT");

    assertThat(lookup.state()).isEqualTo(ListingState.DELISTED);
    assertThat(lookup.delistedOn()).isEqualTo(LocalDate.of(2018, 10, 10));
    server.takeRequest();
    assertThat(server.takeRequest().getPath())
        .startsWith("/v3/reference/tickers?ticker=SYNT&active=false&limit=1&apiKey=");
  }

  @Test
  void inactiveRecordWithoutDateIsStillADelisting() {
    json(404, "{}");
    json(200, "{\"status\":\"OK\",\"results\":[{\"ticker\":\"OLD\",\"active\":false}]}");

    assertThat(adapter.lookup("OLD")).isEqualTo(ListingLookup.delisted(null));
  }

  @Test
  void tickerUnknownToMassiveIsNotFound() {
    json(404, "{}");
    json(200, "{\"status\":\"OK\",\"results\":[],\"count\":0}");

    assertThat(adapter.lookup("CETES91")).isEqualTo(ListingLookup.notFound());
  }

  @Test
  void rateLimitIsAnErrorNotAVerdict() {
    json(429, "{\"status\":\"ERROR\"}");

    assertThatThrownBy(() -> adapter.lookup("SYNT"))
        .isInstanceOf(ExternalProviderRateLimitException.class);
  }

  @Test
  void serverErrorIsAnErrorNotAVerdict() {
    json(500, "{}");

    assertThatThrownBy(() -> adapter.lookup("SYNT"))
        .isInstanceOf(ExternalProviderUpstreamException.class);
  }

  private void json(int status, String body) {
    server.enqueue(
        new MockResponse()
            .setResponseCode(status)
            .addHeader("Content-Type", "application/json")
            .setBody(body));
  }
}
