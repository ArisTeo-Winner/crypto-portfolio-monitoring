package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.twelvedata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.domain.exception.TwelveDataException;
import com.mx.cryptomonitor.marketdata.domain.exception.TwelveDataInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.QuoteFreshness;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.twelvedata.TwelveDataAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/**
 * TwelveData {@code /quote} (ADR-0040 F3): trae la fecha de la sesión, así que entra al filtro de
 * antigüedad de F0. Respuestas reales del 2026-11-20.
 */
class TwelveDataQuoteEndpointTest {

  private static final Instant NOW = Instant.parse("2026-11-20T22:00:00Z");

  private MockWebServer server;
  private TwelveDataAdapter adapter;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    adapter =
        new TwelveDataAdapter(
            WebClient.builder().build(),
            server.url("/").toString().replaceAll("/$", ""),
            "test-key",
            QuoteFreshness.of(Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofDays(10)));
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void latestPriceComesFromTheQuoteEndpointClose() throws Exception {
    json(
        """
        {"symbol":"AAPL","exchange":"NASDAQ","mic_code":"XNGS","currency":"USD",
         "datetime":"2026-11-20","timestamp":1795185000,"close":"342.56000",
         "is_market_open":false}
        """);

    assertThat(adapter.getLatest("AAPL")).contains(new BigDecimal("342.56000"));
    assertThat(server.takeRequest().getPath()).startsWith("/quote?symbol=AAPL&apikey=");
  }

  @Test
  void quoteFromADelistedTickerIsTooOldToBeTodaysPrice() {
    json("{\"symbol\":\"SYNT\",\"datetime\":\"2018-10-09\",\"close\":\"40.99\"}");

    assertThat(adapter.getLatest("SYNT")).isEmpty();
  }

  @Test
  void intradayDatetimeIsReadByItsDate() {
    json("{\"symbol\":\"AAPL\",\"datetime\":\"2026-11-20 15:59:00\",\"close\":\"342.10\"}");

    assertThat(adapter.getLatest("AAPL")).contains(new BigDecimal("342.10"));
  }

  @Test
  void symbolOutsideThePlanIsAProviderLimitNotAnUnknownSymbol() {
    json(
        """
        {"code":404,"message":"This symbol is available starting with the Grow or Venture plan.
         Consider upgrading now at https://twelvedata.com/pricing","status":"error"}
        """);

    assertThatThrownBy(() -> adapter.getLatest("SYNT"))
        .isInstanceOf(TwelveDataException.class)
        .isNotInstanceOf(TwelveDataInvalidSymbolException.class);
  }

  @Test
  void planRestrictionSentAsHttp404IsAlsoAProviderLimit() {
    // Así responde la API real (SYNT:LSE en plan gratuito, 2026-11-20): HTTP 404 con el aviso.
    server.enqueue(
        new MockResponse()
            .setResponseCode(404)
            .addHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":404,\"message\":\"This symbol is available starting with the Grow or"
                    + " Venture plan.\",\"status\":\"error\"}"));

    assertThatThrownBy(() -> adapter.getLatest("SYNT:LSE"))
        .isInstanceOf(TwelveDataException.class)
        .isNotInstanceOf(TwelveDataInvalidSymbolException.class);
  }

  @Test
  void http404WithoutPlanNoticeIsStillAnUnknownSymbol() {
    server.enqueue(new MockResponse().setResponseCode(404).setBody("Not Found"));

    assertThatThrownBy(() -> adapter.getLatest("ZZZZ"))
        .isInstanceOf(TwelveDataInvalidSymbolException.class);
  }

  @Test
  void realUnknownSymbolIsStillReportedAsSuch() {
    json(
        "{\"code\":404,\"message\":\"**symbol** not found: ZZZZ. Please specify it correctly"
            + " according to API Documentation.\",\"status\":\"error\"}");

    assertThatThrownBy(() -> adapter.getLatest("ZZZZ"))
        .isInstanceOf(TwelveDataInvalidSymbolException.class);
  }

  private void json(String body) {
    server.enqueue(new MockResponse().addHeader("Content-Type", "application/json").setBody(body));
  }
}
