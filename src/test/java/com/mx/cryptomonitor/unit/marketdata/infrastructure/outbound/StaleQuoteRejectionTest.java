package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.infrastructure.outbound.QuoteFreshness;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.alphavantage.AlphaVantageAdapter;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.eodhd.EodhdAdapter;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.massive.MassiveAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/**
 * ADR-0040 F0: una cotización que el proveedor fecha hace más de {@code max-age} no se sirve como
 * precio actual. Caso real: Massive devolvió para SYNT (Syntel, baja en NASDAQ 2018-10-10) el
 * cierre de 40.99 del 2018-10-09, que acabó valuando una posición.
 */
class StaleQuoteRejectionTest {

  private static final Instant NOW = Instant.parse("2026-11-20T19:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final QuoteFreshness TEN_DAYS = QuoteFreshness.of(CLOCK, Duration.ofDays(10));

  private static final long SYNTEL_LAST_BAR_MILLIS = 1539072000000L; // 2018-10-09
  private static final long YESTERDAY_MILLIS = Instant.parse("2026-11-19T05:00:00Z").toEpochMilli();

  private MockWebServer server;
  private String baseUrl;

  @BeforeEach
  void start() throws Exception {
    server = new MockWebServer();
    server.start();
    String url = server.url("/").toString();
    baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  @AfterEach
  void stop() throws Exception {
    server.shutdown();
  }

  @Test
  void massiveDiscardsTheLastBarOfADelistedTicker() {
    enqueue(massiveBar(SYNTEL_LAST_BAR_MILLIS, "40.99"));

    assertThat(massive(TEN_DAYS).getLatest("SYNT")).isEmpty();
  }

  @Test
  void massiveServesARecentBar() {
    enqueue(massiveBar(YESTERDAY_MILLIS, "115.97"));

    assertThat(massive(TEN_DAYS).getLatest("AAPL")).contains(new BigDecimal("115.97"));
  }

  @Test
  void massiveServesABarWithoutDateBecauseOnlyDatedQuotesAreJudged() {
    enqueue("""
        {"status":"OK","results":[{"T":"AAPL","c":115.97}]}
        """);

    assertThat(massive(TEN_DAYS).getLatest("AAPL")).contains(new BigDecimal("115.97"));
  }

  @Test
  void massiveWithFilterDisabledKeepsThePreviousBehaviour() {
    enqueue(massiveBar(SYNTEL_LAST_BAR_MILLIS, "40.99"));

    assertThat(massive(QuoteFreshness.disabled()).getLatest("SYNT"))
        .contains(new BigDecimal("40.99"));
  }

  @Test
  void eodhdDiscardsAQuoteTimestampedYearsAgo() {
    enqueue(eodhdQuote(SYNTEL_LAST_BAR_MILLIS / 1000, "40.99"));

    assertThat(eodhd().getLatest("SYNT")).isEmpty();
  }

  @Test
  void eodhdServesARecentQuote() {
    enqueue(eodhdQuote(YESTERDAY_MILLIS / 1000, "230.15"));

    assertThat(eodhd().getLatest("AAPL")).contains(new BigDecimal("230.15"));
  }

  @Test
  void eodhdServesAQuoteWhoseTimestampIsNotANumber() {
    enqueue("""
        {"code":"AAPL.US","timestamp":"NA","close":230.15}
        """);

    assertThat(eodhd().getLatest("AAPL")).contains(new BigDecimal("230.15"));
  }

  @Test
  void alphaVantageDiscardsAnOldLatestTradingDay() {
    enqueue(alphaVantageQuote("2018-10-09", "40.99"));

    assertThat(alphaVantage().getLatest("SYNT")).isEmpty();
  }

  @Test
  void alphaVantageServesTheLatestTradingDay() {
    enqueue(alphaVantageQuote("2026-11-19", "230.10"));

    assertThat(alphaVantage().getLatest("AAPL")).contains(new BigDecimal("230.10"));
  }

  @Test
  void freshnessBoundaries() {
    assertThat(TEN_DAYS.isStale(NOW.minus(Duration.ofDays(10)).plusSeconds(1))).isFalse();
    assertThat(TEN_DAYS.isStale(NOW.minus(Duration.ofDays(10)).minusSeconds(1))).isTrue();
    // Un día de operación vale hasta su medianoche UTC; el límite es 2026-11-10T19:00Z.
    assertThat(TEN_DAYS.isStale(LocalDate.parse("2026-11-09"))).isTrue();
    assertThat(TEN_DAYS.isStale(LocalDate.parse("2026-11-10"))).isFalse();
    assertThat(TEN_DAYS.isStale((Instant) null)).isFalse();
  }

  @Test
  void zeroOrMissingMaxAgeDisablesTheFilter() {
    assertThat(QuoteFreshness.of(CLOCK, Duration.ZERO).isEnabled()).isFalse();
    assertThat(QuoteFreshness.of(CLOCK, null).isEnabled()).isFalse();
    assertThat(QuoteFreshness.of(null, Duration.ofDays(10)).isEnabled()).isFalse();
    assertThat(QuoteFreshness.disabled().isStale(Instant.EPOCH)).isFalse();
  }

  private MassiveAdapter massive(QuoteFreshness freshness) {
    return new MassiveAdapter(WebClient.builder().build(), baseUrl, "demo-key", freshness);
  }

  private EodhdAdapter eodhd() {
    return new EodhdAdapter(WebClient.builder().build(), baseUrl, "demo-token", ".US", TEN_DAYS);
  }

  private AlphaVantageAdapter alphaVantage() {
    return new AlphaVantageAdapter(WebClient.builder().build(), baseUrl, "demo-key", TEN_DAYS);
  }

  private void enqueue(String body) {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .setBody(body));
  }

  private static String massiveBar(long startMillis, String close) {
    return """
        {"status":"OK","resultsCount":1,"results":[{"T":"X","c":%s,"t":%d}]}
        """
        .formatted(close, startMillis);
  }

  private static String eodhdQuote(long epochSeconds, String close) {
    return """
        {"code":"X.US","timestamp":%d,"close":%s}
        """
        .formatted(epochSeconds, close);
  }

  private static String alphaVantageQuote(String latestTradingDay, String price) {
    return """
        {"Global Quote":{"01. symbol":"X","05. price":"%s","07. latest trading day":"%s"}}
        """
        .formatted(price, latestTradingDay);
  }
}
