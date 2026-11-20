package com.mx.cryptomonitor.marketdata.infrastructure.configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoSpotPriceProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownCryptoPricePort;
import com.mx.cryptomonitor.marketdata.application.service.CryptoSpotPriceOrchestrator;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.cmc.CoinMarketCapAdapter;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.coinbase.CoinbaseSpotPriceAdapter;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.kraken.KrakenSpotPriceAdapter;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Cadena del precio actual de cripto (ADR-0036): CoinMarketCap → Kraken → Coinbase. */
@Configuration
public class CryptoSpotPriceConfig {

  @Bean
  public AssetPricePort cryptoSpotPriceOrchestrator(
      CoinMarketCapAdapter coinMarketCapAdapter,
      ObjectProvider<KrakenSpotPriceAdapter> krakenSpotPriceAdapter,
      ObjectProvider<CoinbaseSpotPriceAdapter> coinbaseSpotPriceAdapter,
      ObjectProvider<LastKnownCryptoPricePort> lastKnownCryptoPricePort,
      ObjectProvider<CacheManager> cacheManager,
      ObjectProvider<MeterRegistry> meterRegistry) {
    List<CryptoSpotPriceProvider> providers = new ArrayList<>();
    providers.add(coinMarketCapAdapter);
    krakenSpotPriceAdapter.ifAvailable(providers::add);
    coinbaseSpotPriceAdapter.ifAvailable(providers::add);
    return new CryptoSpotPriceOrchestrator(
        providers,
        lastKnownCryptoPricePort.getIfAvailable(),
        cacheManager.getIfAvailable(),
        meterRegistry.getIfAvailable(SimpleMeterRegistry::new));
  }

  @Bean
  @ConditionalOnProperty(
      name = "marketdata.crypto-spot.kraken.enabled",
      havingValue = "true",
      matchIfMissing = true)
  public KrakenSpotPriceAdapter krakenSpotPriceAdapter(
      WebClient webClient,
      @Value("${external.providers.kraken.base-url:https://api.kraken.com}") String baseUrl,
      @Value("${marketdata.crypto-spot.timeout:PT5S}") Duration timeout,
      Clock clock) {
    return new KrakenSpotPriceAdapter(webClient, baseUrl, timeout, clock);
  }

  @Bean
  @ConditionalOnProperty(
      name = "marketdata.crypto-spot.coinbase.enabled",
      havingValue = "true",
      matchIfMissing = true)
  public CoinbaseSpotPriceAdapter coinbaseSpotPriceAdapter(
      WebClient webClient,
      @Value("${external.providers.coinbase.base-url:https://api.coinbase.com}") String baseUrl,
      @Value("${marketdata.crypto-spot.timeout:PT5S}") Duration timeout,
      Clock clock) {
    return new CoinbaseSpotPriceAdapter(webClient, baseUrl, timeout, clock);
  }
}
