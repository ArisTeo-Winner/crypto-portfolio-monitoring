package com.mx.cryptomonitor.unit.asset.infrastructure.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceOutcome;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceStatus;
import com.mx.cryptomonitor.asset.infrastructure.outbound.massive.MassiveListingReferenceAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/** Referencia de listados de EUA en Massive (ADR-0040 F2). Respuesta real de MELI, 2026-11-20. */
class MassiveListingReferenceAdapterTest {

  private MockWebServer server;
  private MassiveListingReferenceAdapter adapter;

  @BeforeEach
  void start() throws Exception {
    server = new MockWebServer();
    server.start();
    adapter =
        new MassiveListingReferenceAdapter(
            WebClient.builder().build(), server.url("/").toString(), "demo-key");
  }

  @AfterEach
  void stop() throws Exception {
    server.shutdown();
  }

  @Test
  void activeListingCarriesFigisAndPrimaryExchange() throws Exception {
    json(
        200,
        """
        {"status":"OK","results":{"ticker":"MELI","name":"Mercado Libre, Inc","market":"stocks",
         "primary_exchange":"XNAS","active":true,"currency_name":"usd",
         "composite_figi":"BBG000GQPB11","share_class_figi":"BBG001SM32G3"}}
        """);

    ReferenceOutcome outcome = adapter.lookup(" meli ");

    assertThat(outcome.status()).isEqualTo(ReferenceStatus.FOUND);
    assertThat(outcome.compositeFigi()).isEqualTo("BBG000GQPB11");
    assertThat(outcome.shareClassFigi()).isEqualTo("BBG001SM32G3");
    assertThat(outcome.primaryMic()).isEqualTo("XNAS");
    assertThat(server.takeRequest().getPath()).startsWith("/v3/reference/tickers/MELI?apiKey=");
  }

  @Test
  void noCurrentListingIsNotFound() {
    json(404, "{\"status\":\"NOT_FOUND\"}");

    assertThat(adapter.lookup("SYNT").status()).isEqualTo(ReferenceStatus.NOT_FOUND);
  }

  @Test
  void inactiveListingIsNotFound() {
    json(200, "{\"status\":\"OK\",\"results\":{\"ticker\":\"OLD\",\"active\":false}}");

    assertThat(adapter.lookup("OLD").status()).isEqualTo(ReferenceStatus.NOT_FOUND);
  }

  @Test
  void rateLimitAndServerErrorsAreErrors() {
    json(429, "{}");
    json(500, "{}");

    assertThat(adapter.lookup("MELI").status()).isEqualTo(ReferenceStatus.ERROR);
    assertThat(adapter.lookup("MELI").status()).isEqualTo(ReferenceStatus.ERROR);
  }

  private void json(int status, String body) {
    server.enqueue(
        new MockResponse()
            .setResponseCode(status)
            .addHeader("Content-Type", "application/json")
            .setBody(body));
  }
}
