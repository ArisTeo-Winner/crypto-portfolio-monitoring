package com.mx.cryptomonitor.marketdata.infrastructure.configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.BmvMarketDataPort;
import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.LocalTickerPort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.StockQuoteProvider;
import com.mx.cryptomonitor.marketdata.application.service.ListingQuoteService;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.SuffixListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.databursatil.BmvListingQuoteProvider;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Ruteo de precio por bolsa (ADR-0040 F3). La tabla bolsa → formato de cada proveedor vive aquí, en
 * configuración, y no en el dominio:
 *
 * <pre>
 * marketdata.listing.providers=eodhd,alphavantage           # orden de consulta
 * marketdata.listing.format.eodhd=XLON:LSE                  # SYNT → SYNT.LSE
 * marketdata.listing.format.alphavantage=XLON:LON           # SYNT → SYNT.LON
 * </pre>
 *
 * <p>Agregar una bolsa es agregar su par {@code MIC:sufijo} a cada proveedor y su MIC a {@code
 * marketdata.listing.routed-mics}. Solo entran proveedores que identifican la bolsa por sufijo del
 * ticker; TwelveData usa un parámetro aparte y en plan gratuito no cotiza Londres ni la BMV.
 *
 * <p>La BMV ({@code XMEX}) la cotiza primero DataBursatil, que no va por sufijo (ADR-0041); EODHD
 * {@code .MX} queda de respaldo. Desde ADR-0032 está en {@code routed-mics}: las posiciones en
 * pesos se valúan con el precio de la BMV.
 */
@Configuration
@Slf4j
public class ListingQuoteConfig {

  static List<ListingQuoteProvider> listingQuoteProviders(
      List<StockQuoteProvider> stockQuoteProviders,
      Environment environment,
      Clock clock,
      List<String> order) {
    List<ListingQuoteProvider> providers = new ArrayList<>();
    for (String name : order) {
      String providerName = name.trim().toLowerCase(Locale.ROOT);
      Map<String, String> suffixByMic =
          parseFormats(environment.getProperty("marketdata.listing.format." + providerName, ""));
      if (suffixByMic.isEmpty()) {
        continue;
      }
      stockQuoteProviders.stream()
          .filter(p -> providerName.equals(p.providerName()))
          .findFirst()
          .ifPresentOrElse(
              p -> providers.add(new SuffixListingQuoteProvider(p, suffixByMic, clock)),
              () ->
                  log.info(
                      "Proveedor {} configurado para cotizar por bolsa pero no esta activo",
                      providerName));
    }
    return providers;
  }

  @Bean
  public ListingQuotePort listingQuotePort(
      List<StockQuoteProvider> stockQuoteProviders,
      Environment environment,
      MarketDataProvider stockQuoteOrchestrator,
      ObjectProvider<LastKnownQuotePort> lastKnownQuotePort,
      ObjectProvider<MeterRegistry> meterRegistry,
      ObjectProvider<BmvMarketDataPort> bmvMarketData,
      ObjectProvider<ListingIdentityQueryPort> listingIdentity,
      Clock clock,
      @Value("${marketdata.listing.routed-mics:XLON,XMEX}") List<String> routedMics,
      @Value("${marketdata.listing.quote-only-mics:}") List<String> quoteOnlyMics,
      @Value("${marketdata.listing.fresh-for:PT4H}") Duration freshFor,
      @Value("${marketdata.listing.providers:eodhd,alphavantage}") List<String> order,
      @Value("${databursatil.token:}") String databursatilToken) {
    List<ListingQuoteProvider> providers = new ArrayList<>();
    BmvMarketDataPort bmv = bmvMarketData.getIfAvailable();
    if (bmv != null && databursatilToken != null && !databursatilToken.isBlank()) {
      providers.add(new BmvListingQuoteProvider(bmv, clock));
    }
    providers.addAll(listingQuoteProviders(stockQuoteProviders, environment, clock, order));
    return new ListingQuoteService(
        providers,
        stockQuoteOrchestrator,
        lastKnownQuotePort.getIfAvailable(),
        new HashSet<>(routedMics),
        new HashSet<>(quoteOnlyMics),
        freshFor,
        meterRegistry.getIfAvailable(SimpleMeterRegistry::new),
        clock,
        localTickers(listingIdentity.getIfAvailable()));
  }

  /** El ticker de la BMV que resolvió la identidad de listados (ADR-0040): MELI → MELIN. */
  static LocalTickerPort localTickers(ListingIdentityQueryPort listingIdentity) {
    if (listingIdentity == null) {
      return LocalTickerPort.NONE;
    }
    return (ticker, compositeCode) ->
        Optional.ofNullable(
            listingIdentity.findLocalTickers(compositeCode, List.of(ticker)).get(ticker));
  }

  /** {@code "XLON:LSE, XMEX:MX"} → {XLON=LSE, XMEX=MX}. Los pares mal formados se ignoran. */
  static Map<String, String> parseFormats(String raw) {
    Map<String, String> formats = new LinkedHashMap<>();
    if (raw == null || raw.isBlank()) {
      return formats;
    }
    for (String pair : raw.split(",")) {
      String[] parts = pair.trim().split(":");
      if (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) {
        formats.put(
            parts[0].trim().toUpperCase(Locale.ROOT), parts[1].trim().toUpperCase(Locale.ROOT));
      }
    }
    return formats;
  }
}
