package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderUpstreamException;
import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.ProviderId;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.coinbase.CoinbaseSpotPriceAdapter;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.kraken.KrakenSpotPriceAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/** Contratos de Kraken Ticker y Coinbase spot, con las respuestas reales del 19.11.2026. */
class CryptoSpotPriceAdaptersTest {

  private static final Instant NOW = Instant.parse("2026-11-19T18:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private MockWebServer server;
  private String baseUrl;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    baseUrl = server.url("").toString().replaceAll("/$", "");
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void krakenReadsTheLastTradeOfTheOnlyResultEntry() throws Exception {
    server.enqueue(
        json(
            """
            {"error":[],"result":{"BNB/USD":{"a":["585.36000","1","1.000"],
            "b":["585.27000","1","1.000"],"c":["585.13000","0.50000"],"v":["2058.78","2850.18"]}}}
            """));

    PriceQuote quote = kraken().latest("BNB").block();

    assertThat(quote.price().amount()).isEqualByComparingTo("585.13");
    assertThat(quote.price().currency()).isEqualTo("USD");
    assertThat(quote.provider()).isEqualTo(ProviderId.KRAKEN);
    assertThat(quote.asOf()).isEqualTo(NOW);
    RecordedRequest request = server.takeRequest();
    assertThat(request.getPath()).isEqualTo("/0/public/Ticker?pair=BNBUSD&assetVersion=1");
  }

  @Test
  void krakenUnknownPairMeansItDoesNotKnowTheSymbol() {
    server.enqueue(json("{\"error\":[\"EQuery:Unknown asset pair\"]}"));

    assertThat(kraken().latest("ZZZQ").blockOptional()).isEmpty();
  }

  @Test
  void krakenRateLimitAndOtherErrorsAreFailures() {
    server.enqueue(json("{\"error\":[\"EGeneral:Too many requests\"]}"));
    server.enqueue(new MockResponse().setResponseCode(503));

    assertThatThrownBy(() -> kraken().latest("BTC").block())
        .isInstanceOf(ExternalProviderRateLimitException.class);
    assertThatThrownBy(() -> kraken().latest("BTC").block())
        .isInstanceOf(ExternalProviderUpstreamException.class)
        .hasMessageContaining("503");
  }

  @Test
  void coinbaseReadsTheSpotAmount() throws Exception {
    server.enqueue(
        json("{\"data\":{\"amount\":\"62733.645\",\"base\":\"BTC\",\"currency\":\"USD\"}}"));

    PriceQuote quote = coinbase().latest("BTC").block();

    assertThat(quote.price().amount()).isEqualByComparingTo("62733.645");
    assertThat(quote.provider()).isEqualTo(ProviderId.COINBASE);
    assertThat(server.takeRequest().getPath()).isEqualTo("/v2/prices/BTC-USD/spot");
  }

  @Test
  void coinbase404MeansItDoesNotKnowTheSymbol() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(404)
            .addHeader("Content-Type", "application/json")
            .setBody("{\"error\":\"rpc error: code = NotFound desc = not found\",\"code\":5}"));

    assertThat(coinbase().latest("ZZZQ").blockOptional()).isEmpty();
  }

  @Test
  void coinbaseRateLimitServerErrorAndWrongCurrencyAreFailures() {
    server.enqueue(new MockResponse().setResponseCode(429));
    server.enqueue(new MockResponse().setResponseCode(500));
    server.enqueue(json("{\"data\":{\"amount\":\"1.0\",\"base\":\"BTC\",\"currency\":\"EUR\"}}"));

    assertThatThrownBy(() -> coinbase().latest("BTC").block())
        .isInstanceOf(ExternalProviderRateLimitException.class);
    assertThatThrownBy(() -> coinbase().latest("BTC").block())
        .isInstanceOf(ExternalProviderUpstreamException.class);
    assertThatThrownBy(() -> coinbase().latest("BTC").block())
        .isInstanceOf(ExternalProviderUpstreamException.class);
  }

  private KrakenSpotPriceAdapter kraken() {
    return new KrakenSpotPriceAdapter(
        WebClient.builder().build(), baseUrl, Duration.ofSeconds(2), CLOCK);
  }

  private CoinbaseSpotPriceAdapter coinbase() {
    return new CoinbaseSpotPriceAdapter(
        WebClient.builder().build(), baseUrl, Duration.ofSeconds(2), CLOCK);
  }

  private static MockResponse json(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body);
  }
}
