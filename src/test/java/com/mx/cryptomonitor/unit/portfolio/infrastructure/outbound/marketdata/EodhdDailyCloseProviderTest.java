package com.mx.cryptomonitor.unit.portfolio.infrastructure.outbound.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider.DailyClose;
import com.mx.cryptomonitor.portfolio.domain.exception.UnknownAssetSymbolException;
import com.mx.cryptomonitor.portfolio.infrastructure.outbound.marketdata.EodhdDailyCloseProvider;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/** El almacén guarda el cierre crudo de EODHD, no {@code adjusted_close} (ADR-0034 D2). */
class EodhdDailyCloseProviderTest {

  private MockWebServer server;
  private EodhdDailyCloseProvider provider;

  @BeforeEach
  void startServer() throws Exception {
    server = new MockWebServer();
    server.start();
    String baseUrl = server.url("/").toString().replaceAll("/$", "");
    provider = new EodhdDailyCloseProvider(WebClient.builder(), baseUrl, "demo-token");
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void keepsTheRawCloseAndAsksForTheUsListing() throws Exception {
    // Fila real de la documentación de EODHD (MCD.US, 2024-01-02).
    enqueue(
        200,
        """
        [{"date":"2024-01-02","open":295.05,"high":297.28,"low":295.05,"close":297.04,
          "adjusted_close":277.9465,"volume":4458400}]
        """);

    List<DailyClose> closes =
        provider.fetchDailyCloses(
            "US", "MCD", LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 5));

    assertThat(closes)
        .containsExactly(new DailyClose(LocalDate.of(2024, 1, 2), new BigDecimal("297.04")));
    assertThat(server.takeRequest().getPath())
        .contains("/api/eod/MCD.US")
        .contains("from=2024-01-02")
        .contains("to=2024-01-05");
  }

  @Test
  void bmvListingUsesTheMxSuffixWithoutTheSicAsterisk() throws Exception {
    enqueue(200, "[]");

    assertThat(
            provider.fetchDailyCloses(
                "MX", "NVDA*", LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 20)))
        .isEmpty();
    assertThat(server.takeRequest().getPath()).contains("/api/eod/NVDA.MX");
  }

  @Test
  void unknownSymbolLetsTheNextProviderTry() {
    enqueue(404, "Ticker Not Found.");

    assertThatThrownBy(
            () ->
                provider.fetchDailyCloses(
                    "US", "ZZZZ", LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 20)))
        .isInstanceOf(UnknownAssetSymbolException.class);
  }

  @Test
  void withoutTokenItDoesNotServeAnyMarket() {
    EodhdDailyCloseProvider withoutToken =
        new EodhdDailyCloseProvider(WebClient.builder(), "http://localhost", "");

    assertThat(withoutToken.supports("US")).isFalse();
    assertThat(provider.supports("US")).isTrue();
    assertThat(provider.supports("MX")).isTrue();
  }

  private void enqueue(int code, String body) {
    server.enqueue(
        new MockResponse()
            .setResponseCode(code)
            .addHeader("Content-Type", "application/json")
            .setBody(body));
  }
}
