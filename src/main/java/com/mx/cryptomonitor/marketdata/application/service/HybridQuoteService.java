package com.mx.cryptomonitor.marketdata.application.service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.BmvMarketDataPort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.MxnSymbolLookupPort;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnFxRateProviderPort;
import com.mx.cryptomonitor.marketdata.domain.exception.DataBursatilException;
import com.mx.cryptomonitor.marketdata.domain.model.BmvFxQuote;
import com.mx.cryptomonitor.marketdata.domain.model.BmvQuote;
import com.mx.cryptomonitor.marketdata.domain.model.BmvSeries;
import com.mx.cryptomonitor.marketdata.domain.model.HybridPriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.MarketFxSnapshotEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketPriceSnapshotEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketFxSnapshotRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketPriceSnapshotRepository;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Selecciona el proveedor de cotizaciones segun la moneda del activo: DataBursatil/BMV para MXN, el
 * orquestador de proveedores existente (Twelve Data/Alpha Vantage/Massive) para USD.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HybridQuoteService {

  private static final String MXN = "MXN";
  private static final String BMV_EXCHANGE = "BMV";
  private static final String USD_MXN_TICKER = "USDMXN";
  private static final String PROVIDER = "DATABURSATIL";
  // Cada emisora se pide en sus dos formas (BmvSeries) y DataBursatil acepta 50 por petición.
  private static final int BATCH_SIZE = 25;

  private final BmvMarketDataPort databursatil;
  private final MarketDataProvider stockQuoteOrchestrator;
  private final MxnSymbolLookupPort mxnSymbolLookupPort;
  private final MarketPriceSnapshotRepository snapshotRepository;
  private final MarketFxSnapshotRepository fxSnapshotRepository;
  private final UsdMxnFxRateProviderPort primaryFxRateProvider;
  private final ListingIdentityQueryPort listingIdentity;

  @Value("${marketdata.databursatil.refresh.enabled:true}")
  private boolean scheduledRefreshEnabled;

  /** Precio actual: MXN via DataBursatil/BMV, USD via el orquestador de proveedores existente. */
  public HybridPriceQuote getCurrentPrice(String symbol, String currency, String exchange) {
    if (MXN.equalsIgnoreCase(currency)) {
      return getMxnPrice(symbol, exchange);
    }
    return getUsdPrice(symbol);
  }

  private HybridPriceQuote getMxnPrice(String symbol, String exchange) {
    String bolsa = (exchange == null || exchange.isBlank()) ? BMV_EXCHANGE : exchange;

    List<String> series = seriesOf(symbol, localTickers(List.of(symbol)));
    Map<String, BmvQuote> quotes = databursatil.getQuotes(series, bolsa).block();
    BmvQuote quote =
        BmvSeries.pick(quotes, series)
            .orElseThrow(
                () ->
                    new DataBursatilException(
                        "DataBursatil no devolvio cotizacion para " + symbol));

    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    saveSnapshot(symbol, bolsa, MXN, quote, now);
    return new HybridPriceQuote(symbol, BigDecimal.valueOf(quote.u()), MXN, PROVIDER, now);
  }

  private HybridPriceQuote getUsdPrice(String symbol) {
    BigDecimal price =
        stockQuoteOrchestrator.getLatest(symbol).orElseThrow(NoSuchElementException::new);
    return new HybridPriceQuote(
        symbol, price, "USD", "orchestrator", OffsetDateTime.now(ZoneOffset.UTC));
  }

  /**
   * Tipo de cambio USD/MXN actual, cacheado en market_fx_snapshot. Primario: Banxico SIE (FIX,
   * serie SF43718) via {@link UsdMxnFxRateProviderPort}. Secundario (fallback): DataBursatil
   * /divisas, usado cuando el primario no tiene dato o falla.
   */
  public BigDecimal getUsdMxnRate() {
    try {
      Optional<BigDecimal> primaryRate = primaryFxRateProvider.fetchUsdMxnRate();
      if (primaryRate.isPresent()) {
        persistFxSnapshot(primaryRate.get(), null, null, primaryFxRateProvider.providerName());
        return primaryRate.get();
      }
      log.warn(
          "Proveedor primario FX ({}) no devolvio USD/MXN; usando DataBursatil como fallback",
          primaryFxRateProvider.providerName());
    } catch (RuntimeException ex) {
      log.warn(
          "Proveedor primario FX ({}) fallo; usando DataBursatil como fallback",
          primaryFxRateProvider.providerName(),
          ex);
    }

    BmvFxQuote fx = databursatil.getFxRate(USD_MXN_TICKER).block();
    if (fx == null) {
      throw new DataBursatilException("DataBursatil no devolvio tipo de cambio USD/MXN");
    }
    BigDecimal rate = BigDecimal.valueOf(fx.u());
    persistFxSnapshot(rate, BigDecimal.valueOf(fx.c()), BigDecimal.valueOf(fx.m()), PROVIDER);
    return rate;
  }

  private void persistFxSnapshot(
      BigDecimal rate, BigDecimal absChange, BigDecimal pctChange, String provider) {
    fxSnapshotRepository.save(
        MarketFxSnapshotEntity.builder()
            .ticker(USD_MXN_TICKER)
            .rate(rate)
            .absChange(absChange)
            .pctChange(pctChange)
            .provider(provider)
            .quoteAt(OffsetDateTime.now(ZoneOffset.UTC))
            .build());
  }

  /** Refresco batch de todos los simbolos MXN en uso, en lotes de {@value #BATCH_SIZE}. */
  public void refreshAllMxnPortfolios() {
    List<String> symbols = mxnSymbolLookupPort.findDistinctMxnSymbols();
    if (symbols.isEmpty()) {
      return;
    }

    Map<String, String> localTickers = localTickers(symbols);
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    for (int start = 0; start < symbols.size(); start += BATCH_SIZE) {
      List<String> batch = symbols.subList(start, Math.min(start + BATCH_SIZE, symbols.size()));
      List<String> series =
          batch.stream().flatMap(s -> seriesOf(s, localTickers).stream()).toList();

      Map<String, BmvQuote> quotes;
      try {
        quotes = databursatil.getQuotes(series, BMV_EXCHANGE).block();
      } catch (DataBursatilException ex) {
        // DataBursatil responde 400 si ninguna emisora del lote existe; los demás lotes siguen.
        log.warn("Lote de cotizaciones MXN rechazado por DataBursatil: {}", ex.getMessage());
        continue;
      }
      for (String symbol : batch) {
        BmvSeries.pick(quotes, seriesOf(symbol, localTickers))
            .ifPresent(
                quote -> saveSnapshot(BmvSeries.base(symbol), BMV_EXCHANGE, MXN, quote, now));
      }
    }
  }

  /**
   * Ticker de la BMV de los valores del SIC que lo tienen distinto (MELI → MELIN), resuelto por la
   * identidad de listados (ADR-0040). Los demás se piden en sus dos formas (BmvSeries).
   */
  private Map<String, String> localTickers(Collection<String> symbols) {
    return listingIdentity.findLocalTickers(ListingMarkets.MX, symbols);
  }

  private static List<String> seriesOf(String symbol, Map<String, String> localTickers) {
    return BmvSeries.candidates(symbol, localTickers.get(symbol.trim().toUpperCase(Locale.ROOT)));
  }

  @Scheduled(cron = "${marketdata.databursatil.refresh.cron:0 */5 9-15 * * MON-FRI}")
  public void scheduledRefresh() {
    if (!scheduledRefreshEnabled) {
      return;
    }
    try {
      refreshAllMxnPortfolios();
    } catch (RuntimeException ex) {
      log.warn("Refresco periodico de cotizaciones MXN fallo", ex);
    }
  }

  private void saveSnapshot(
      String symbol, String exchange, String currency, BmvQuote quote, OffsetDateTime timestamp) {
    // Concepto DataBursatil: u=ultimo p=promedio a=apertura x=maximo n=minimo
    // c=cambio m=cambio% v=volumen i=importe operado
    MarketPriceSnapshotEntity snapshot =
        MarketPriceSnapshotEntity.builder()
            .assetSymbol(symbol)
            .exchange(exchange)
            .currency(currency)
            .priceClose(BigDecimal.valueOf(quote.u()))
            .priceOpen(BigDecimal.valueOf(quote.a()))
            .priceHigh(BigDecimal.valueOf(quote.x()))
            .priceLow(BigDecimal.valueOf(quote.n()))
            .priceAvg(BigDecimal.valueOf(quote.p()))
            .priceChange(BigDecimal.valueOf(quote.c()))
            .pctChange(BigDecimal.valueOf(quote.m()))
            .volume((long) quote.v())
            .importeOperado(BigDecimal.valueOf(quote.i()))
            .provider(PROVIDER)
            .quoteTimestamp(timestamp)
            .build();
    snapshotRepository.save(snapshot);
  }
}
