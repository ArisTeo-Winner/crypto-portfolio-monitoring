package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;

import com.mx.cryptomonitor.marketdata.application.port.out.CryptoSpotPriceProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownCryptoPricePort;
import com.mx.cryptomonitor.marketdata.application.service.CryptoSpotPriceOrchestrator;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapAccessException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapInvalidParamException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapServerException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapSymbolNotFoundException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderUpstreamException;
import com.mx.cryptomonitor.marketdata.domain.model.AssetType;
import com.mx.cryptomonitor.marketdata.domain.model.Money;
import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.ProviderId;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import reactor.core.publisher.Mono;

/** Cadena del precio actual de cripto (ADR-0036). */
@ExtendWith(MockitoExtension.class)
class CryptoSpotPriceOrchestratorTest {

  private static final Instant NOW = Instant.parse("2026-11-19T18:00:00Z");

  @Mock private CryptoSpotPriceProvider coinMarketCap;
  @Mock private CryptoSpotPriceProvider kraken;
  @Mock private CryptoSpotPriceProvider coinbase;
  @Mock private LastKnownCryptoPricePort lastKnown;

  private SimpleMeterRegistry meterRegistry;
  private CryptoSpotPriceOrchestrator orchestrator;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    orchestrator =
        new CryptoSpotPriceOrchestrator(
            List.of(coinMarketCap, kraken, coinbase),
            lastKnown,
            new ConcurrentMapCacheManager(CryptoSpotPriceOrchestrator.CACHE_NAME),
            meterRegistry);
    lenient().when(coinMarketCap.providerName()).thenReturn("coinmarketcap");
    lenient().when(kraken.providerName()).thenReturn("kraken");
    lenient().when(coinbase.providerName()).thenReturn("coinbase");
  }

  @Test
  void healthyPrimaryAnswersAndIsRemembered() {
    PriceQuote cmc = quote("BNB", "585.30", ProviderId.COINMARKETCAP);
    when(coinMarketCap.latest("BNB")).thenReturn(Mono.just(cmc));

    assertThat(orchestrator.getCryptoPrice("bnb").block()).isEqualTo(cmc);

    verifyNoInteractions(kraken, coinbase);
    verify(lastKnown).save(cmc);
    assertThat(served("coinmarketcap")).isEqualTo(1.0);
  }

  @Test
  void secondCallWithinTheCacheWindowDoesNotCallAnyProvider() {
    when(coinMarketCap.latest("BNB"))
        .thenReturn(Mono.just(quote("BNB", "585.30", ProviderId.COINMARKETCAP)));

    orchestrator.getCryptoPrice("BNB").block();
    orchestrator.getCryptoPrice("bnb").block();

    verify(coinMarketCap, times(1)).latest("BNB");
  }

  @Test
  void accessErrorOfThePrimaryFallsBackToKraken() {
    PriceQuote krakenQuote = quote("HYPE", "68.80", ProviderId.KRAKEN);
    when(coinMarketCap.latest("HYPE"))
        .thenReturn(Mono.error(new CoinMarketCapAccessException("HTTP 402")));
    when(kraken.latest("HYPE")).thenReturn(Mono.just(krakenQuote));

    assertThat(orchestrator.getCryptoPrice("HYPE").block()).isEqualTo(krakenQuote);

    verifyNoInteractions(coinbase);
    verify(lastKnown).save(krakenQuote);
    assertThat(fallback("coinmarketcap", "access")).isEqualTo(1.0);
    assertThat(served("kraken")).isEqualTo(1.0);
  }

  @Test
  void krakenDownOrUnawareFallsBackToCoinbase() {
    PriceQuote coinbaseQuote = quote("BNB", "585.35", ProviderId.COINBASE);
    when(coinMarketCap.latest("BNB"))
        .thenReturn(Mono.error(new CoinMarketCapServerException("Server Error 500")));
    when(kraken.latest("BNB")).thenReturn(Mono.empty());
    when(coinbase.latest("BNB")).thenReturn(Mono.just(coinbaseQuote));

    assertThat(orchestrator.getCryptoPrice("BNB").block()).isEqualTo(coinbaseQuote);

    assertThat(fallback("kraken", "not_found")).isEqualTo(1.0);
  }

  @Test
  void timeoutsAlsoFallBack() {
    PriceQuote coinbaseQuote = quote("BTC", "62733.645", ProviderId.COINBASE);
    when(coinMarketCap.latest("BTC")).thenReturn(Mono.error(new TimeoutException()));
    when(kraken.latest("BTC"))
        .thenReturn(Mono.error(new ExternalProviderUpstreamException("kraken", "HTTP 503")));
    when(coinbase.latest("BTC")).thenReturn(Mono.just(coinbaseQuote));

    assertThat(orchestrator.getCryptoPrice("BTC").block()).isEqualTo(coinbaseQuote);
    assertThat(fallback("coinmarketcap", "timeout")).isEqualTo(1.0);
  }

  @Test
  void allProvidersDownServesTheLastKnownPriceWithItsOriginalTimeAndProvider() {
    PriceQuote stale =
        new PriceQuote(
            "BNB",
            AssetType.CRYPTO,
            new Money(new BigDecimal("580.00"), "USD"),
            NOW.minusSeconds(3_600),
            ProviderId.KRAKEN);
    when(coinMarketCap.latest("BNB"))
        .thenReturn(Mono.error(new CoinMarketCapAccessException("HTTP 402")));
    when(kraken.latest("BNB"))
        .thenReturn(Mono.error(new ExternalProviderUpstreamException("kraken", "HTTP 503")));
    when(coinbase.latest("BNB")).thenReturn(Mono.empty());
    when(lastKnown.find("BNB")).thenReturn(Optional.of(stale));

    PriceQuote served = orchestrator.getCryptoPrice("BNB").block();

    assertThat(served).isEqualTo(stale);
    assertThat(served.asOf()).isEqualTo(NOW.minusSeconds(3_600));
    verify(lastKnown, never()).save(any());
    assertThat(served("last_known")).isEqualTo(1.0);
  }

  @Test
  void withoutLastKnownTheErrorOfThePrimaryIsReturned() {
    CoinMarketCapAccessException primary = new CoinMarketCapAccessException("HTTP 402");
    when(coinMarketCap.latest("BNB")).thenReturn(Mono.error(primary));
    when(kraken.latest("BNB")).thenReturn(Mono.empty());
    when(coinbase.latest("BNB")).thenReturn(Mono.empty());
    when(lastKnown.find("BNB")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> orchestrator.getCryptoPrice("BNB").block()).isSameAs(primary);
  }

  @Test
  void networkErrorOfThePrimaryWithNothingToServeBecomesA502Error() {
    when(coinMarketCap.latest("ZZZQ"))
        .thenReturn(Mono.error(new IllegalStateException("Connection refused")));
    when(kraken.latest("ZZZQ")).thenReturn(Mono.empty());
    when(coinbase.latest("ZZZQ")).thenReturn(Mono.empty());
    when(lastKnown.find("ZZZQ")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> orchestrator.getCryptoPrice("ZZZQ").block())
        .isInstanceOf(CoinMarketCapServerException.class)
        .hasRootCauseMessage("Connection refused");
  }

  @Test
  void unknownSymbolForThePrimaryStopsTheChain() {
    when(coinMarketCap.latest("ZZZQ"))
        .thenReturn(Mono.error(new CoinMarketCapSymbolNotFoundException("Symbol not found")));

    assertThatThrownBy(() -> orchestrator.getCryptoPrice("ZZZQ").block())
        .isInstanceOf(CoinMarketCapSymbolNotFoundException.class);

    verifyNoInteractions(kraken, coinbase, lastKnown);
  }

  @Test
  void blankOrMalformedSymbolIsRejectedWithoutCallingAnyone() {
    assertThatThrownBy(() -> orchestrator.getCryptoPrice(" ").block())
        .isInstanceOf(CoinMarketCapInvalidParamException.class);
    assertThatThrownBy(() -> orchestrator.getCryptoPrice("BTC/USD").block())
        .isInstanceOf(CoinMarketCapInvalidParamException.class);

    verifyNoInteractions(coinMarketCap, kraken, coinbase, lastKnown);
  }

  @Test
  void amountIsThePriceOfTheServedQuote() {
    when(coinMarketCap.latest("BNB"))
        .thenReturn(Mono.just(quote("BNB", "585.30", ProviderId.COINMARKETCAP)));

    assertThat(orchestrator.getCryptoPriceAmount("BNB").block()).isEqualByComparingTo("585.30");
  }

  private static PriceQuote quote(String symbol, String price, ProviderId provider) {
    return new PriceQuote(
        symbol, AssetType.CRYPTO, new Money(new BigDecimal(price), "USD"), NOW, provider);
  }

  private double served(String source) {
    return meterRegistry.get("marketdata.crypto.served").tag("source", source).counter().count();
  }

  private double fallback(String from, String reason) {
    return meterRegistry
        .get("marketdata.crypto.fallback")
        .tag("from", from)
        .tag("reason", reason)
        .counter()
        .count();
  }
}
