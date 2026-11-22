package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.BmvMarketDataPort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.MxnSymbolLookupPort;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnFxRateProviderPort;
import com.mx.cryptomonitor.marketdata.application.service.HybridQuoteService;
import com.mx.cryptomonitor.marketdata.domain.exception.DataBursatilException;
import com.mx.cryptomonitor.marketdata.domain.model.BmvFxQuote;
import com.mx.cryptomonitor.marketdata.domain.model.BmvQuote;
import com.mx.cryptomonitor.marketdata.domain.model.HybridPriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.MarketFxSnapshotEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketPriceSnapshotEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketFxSnapshotRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketPriceSnapshotRepository;

import reactor.core.publisher.Mono;

@ExtendWith(MockitoExtension.class)
class HybridQuoteServiceTest {

  @Mock private BmvMarketDataPort databursatil;
  @Mock private MarketDataProvider stockQuoteOrchestrator;
  @Mock private MxnSymbolLookupPort mxnSymbolLookupPort;
  @Mock private MarketPriceSnapshotRepository snapshotRepository;
  @Mock private MarketFxSnapshotRepository fxSnapshotRepository;
  @Mock private UsdMxnFxRateProviderPort primaryFxRateProvider;
  @Mock private ListingIdentityQueryPort listingIdentity;

  @InjectMocks private HybridQuoteService hybridQuoteService;

  // -------------------------------------------------------------------------
  // C4a — MXN usa DataBursatil, no el orquestador
  // -------------------------------------------------------------------------

  @Test
  void getCurrentPriceForMxnUsesDataBursatilAndFindsAnIssuerWithItsSeriesInTheName() {
    BmvQuote quote =
        new BmvQuote(
            11.25,
            11.20,
            11.10,
            11.30,
            11.00,
            0.05,
            0.40,
            100000.0,
            11.10,
            1125000.0,
            "2026-07-01 14:00:00");
    // Antes se pedía AMXB* y DataBursatil respondía 400: la serie B ya va en el nombre.
    when(databursatil.getQuotes(List.of("AMXB", "AMXB*"), "BMV"))
        .thenReturn(Mono.just(Map.of("AMXB", quote)));

    HybridPriceQuote result = hybridQuoteService.getCurrentPrice("AMXB", "MXN", "BMV");

    assertThat(result.symbol()).isEqualTo("AMXB");
    assertThat(result.currency()).isEqualTo("MXN");
    assertThat(result.provider()).isEqualTo("DATABURSATIL");
    assertThat(result.price()).isEqualByComparingTo("11.25");
    verify(databursatil).getQuotes(List.of("AMXB", "AMXB*"), "BMV");
    verify(snapshotRepository).save(any());
    verifyNoInteractions(stockQuoteOrchestrator);
  }

  // -------------------------------------------------------------------------
  // C4b — USD usa el orquestador existente, no DataBursatil
  // -------------------------------------------------------------------------

  @Test
  void getCurrentPriceForUsdUsesExistingStockQuoteOrchestrator() {
    when(stockQuoteOrchestrator.getLatest("AAPL"))
        .thenReturn(Optional.of(new BigDecimal("150.25")));

    HybridPriceQuote result = hybridQuoteService.getCurrentPrice("AAPL", "USD", "NASDAQ");

    assertThat(result.symbol()).isEqualTo("AAPL");
    assertThat(result.currency()).isEqualTo("USD");
    assertThat(result.provider()).isEqualTo("orchestrator");
    assertThat(result.price()).isEqualByComparingTo("150.25");
    verify(stockQuoteOrchestrator).getLatest("AAPL");
    verifyNoInteractions(databursatil);
  }

  // -------------------------------------------------------------------------
  // C4c — tipo de cambio USD/MXN
  // -------------------------------------------------------------------------

  @Test
  void getUsdMxnRateUsesBanxicoPrimaryAndPersistsWithBanxicoProvider() {
    when(primaryFxRateProvider.fetchUsdMxnRate())
        .thenReturn(Optional.of(new BigDecimal("17.6425")));
    when(primaryFxRateProvider.providerName()).thenReturn("BANXICO");

    BigDecimal rate = hybridQuoteService.getUsdMxnRate();

    assertThat(rate).isEqualByComparingTo("17.6425");
    verify(databursatil, never()).getFxRate(any());

    ArgumentCaptor<MarketFxSnapshotEntity> captor =
        ArgumentCaptor.forClass(MarketFxSnapshotEntity.class);
    verify(fxSnapshotRepository).save(captor.capture());
    MarketFxSnapshotEntity saved = captor.getValue();
    assertThat(saved.getTicker()).isEqualTo("USDMXN");
    assertThat(saved.getRate()).isEqualByComparingTo("17.6425");
    assertThat(saved.getProvider()).isEqualTo("BANXICO");
  }

  @Test
  void getUsdMxnRateFallsBackToDataBursatilWhenPrimaryHasNoDatum() {
    when(primaryFxRateProvider.fetchUsdMxnRate()).thenReturn(Optional.empty());
    BmvFxQuote fx = new BmvFxQuote(17.5249, 0.09, 0.0149, "2026-06-26 02:31:00");
    when(databursatil.getFxRate("USDMXN")).thenReturn(Mono.just(fx));

    BigDecimal rate = hybridQuoteService.getUsdMxnRate();

    assertThat(rate).isEqualByComparingTo("17.5249");

    ArgumentCaptor<MarketFxSnapshotEntity> captor =
        ArgumentCaptor.forClass(MarketFxSnapshotEntity.class);
    verify(fxSnapshotRepository).save(captor.capture());
    MarketFxSnapshotEntity saved = captor.getValue();
    assertThat(saved.getTicker()).isEqualTo("USDMXN");
    assertThat(saved.getRate()).isEqualByComparingTo("17.5249");
    assertThat(saved.getProvider()).isEqualTo("DATABURSATIL");
  }

  @Test
  void getUsdMxnRateFallsBackToDataBursatilWhenPrimaryThrows() {
    when(primaryFxRateProvider.fetchUsdMxnRate()).thenThrow(new RuntimeException("Banxico caido"));
    BmvFxQuote fx = new BmvFxQuote(17.5249, 0.09, 0.0149, "2026-06-26 02:31:00");
    when(databursatil.getFxRate("USDMXN")).thenReturn(Mono.just(fx));

    BigDecimal rate = hybridQuoteService.getUsdMxnRate();

    assertThat(rate).isEqualByComparingTo("17.5249");
    verify(fxSnapshotRepository).save(any());
  }

  // -------------------------------------------------------------------------
  // C4d — refresco batch en lotes de maximo 50
  // -------------------------------------------------------------------------

  @Test
  void getCurrentPriceForASingleSeriesIssuerOrSicStockUsesTheAsteriskForm() {
    when(databursatil.getQuotes(List.of("WALMEX", "WALMEX*"), "BMV"))
        .thenReturn(Mono.just(Map.of("WALMEX*", quote(55.29))));

    assertThat(hybridQuoteService.getCurrentPrice("walmex", "MXN", null).price())
        .isEqualByComparingTo("55.29");
  }

  @Test
  void getCurrentPriceForAnUnknownIssuerFails() {
    when(databursatil.getQuotes(List.of("NOPE", "NOPE*"), "BMV")).thenReturn(Mono.just(Map.of()));

    assertThatThrownBy(() -> hybridQuoteService.getCurrentPrice("NOPE", "MXN", null))
        .isInstanceOf(DataBursatilException.class);
  }

  @Test
  void refreshAllMxnPortfoliosAsksBothSeriesFormsWithinTheFiftyPerRequestLimit() {
    List<String> symbols = IntStream.range(0, 80).mapToObj(i -> "SYM" + i).toList();
    when(mxnSymbolLookupPort.findDistinctMxnSymbols()).thenReturn(symbols);
    when(databursatil.getQuotes(anyList(), eq("BMV"))).thenReturn(Mono.just(Map.of()));

    hybridQuoteService.refreshAllMxnPortfolios();

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
    verify(databursatil, times(4)).getQuotes(captor.capture(), eq("BMV"));
    // 25 emisoras por lote, dos formas cada una: 50, 50, 50 y 10 (5 emisoras).
    assertThat(captor.getAllValues()).extracting(List::size).containsExactly(50, 50, 50, 10);
    assertThat(captor.getAllValues().get(0)).startsWith("SYM0", "SYM0*", "SYM1", "SYM1*");
  }

  @Test
  void refreshAllMxnPortfoliosUsesTheLocalTickerOfSicStocksAndSavesUnderThePositionSymbol() {
    List<String> symbols = List.of("BIMBOA", "MELI", "NVDA", "WALMEX*");
    when(mxnSymbolLookupPort.findDistinctMxnSymbols()).thenReturn(symbols);
    // ADR-0040: MELI del SIC es MELIN en la BMV (comprobante GBM "MELI N"); NVDA es NVDA*
    when(listingIdentity.findLocalTickers("MM", symbols))
        .thenReturn(Map.of("MELI", "MELIN", "NVDA", "NVDA*"));
    when(databursatil.getQuotes(List.of("BIMBOA", "BIMBOA*", "MELIN", "NVDA*", "WALMEX*"), "BMV"))
        .thenReturn(
            Mono.just(
                Map.of(
                    "BIMBOA", quote(71.78),
                    "MELIN", quote(31562.38),
                    "NVDA*", quote(3350.0),
                    "WALMEX*", quote(55.29))));

    hybridQuoteService.refreshAllMxnPortfolios();

    ArgumentCaptor<MarketPriceSnapshotEntity> saved =
        ArgumentCaptor.forClass(MarketPriceSnapshotEntity.class);
    verify(snapshotRepository, times(4)).save(saved.capture());
    assertThat(saved.getAllValues())
        .extracting(MarketPriceSnapshotEntity::getAssetSymbol)
        .containsExactly("BIMBOA", "MELI", "NVDA", "WALMEX");
    assertThat(saved.getAllValues().get(1).getPriceClose()).isEqualByComparingTo("31562.38");
  }

  @Test
  void getCurrentPriceOfASicStockAsksOnlyForItsLocalTicker() {
    when(listingIdentity.findLocalTickers("MM", List.of("MELI")))
        .thenReturn(Map.of("MELI", "MELIN"));
    when(databursatil.getQuotes(List.of("MELIN"), "BMV"))
        .thenReturn(Mono.just(Map.of("MELIN", quote(31562.38))));

    HybridPriceQuote result = hybridQuoteService.getCurrentPrice("MELI", "MXN", null);

    assertThat(result.price()).isEqualByComparingTo("31562.38");
    assertThat(result.symbol()).isEqualTo("MELI");
  }

  @Test
  void aRejectedBatchDoesNotStopTheOthers() {
    List<String> symbols = IntStream.range(0, 30).mapToObj(i -> "SYM" + i).toList();
    when(mxnSymbolLookupPort.findDistinctMxnSymbols()).thenReturn(symbols);
    when(databursatil.getQuotes(anyList(), eq("BMV")))
        .thenThrow(new DataBursatilException("Emisoras y/o series desconocidas"))
        .thenReturn(Mono.just(Map.of("SYM25", quote(10.0))));

    hybridQuoteService.refreshAllMxnPortfolios();

    verify(databursatil, times(2)).getQuotes(anyList(), eq("BMV"));
    verify(snapshotRepository).save(any());
  }

  private static BmvQuote quote(double last) {
    return new BmvQuote(last, 0, last, 0, 0, 0, 0, 0, 0, 0, "2026-11-20 14:16:00");
  }

  @Test
  void refreshAllMxnPortfoliosDoesNothingWhenNoMxnSymbolsExist() {
    when(mxnSymbolLookupPort.findDistinctMxnSymbols()).thenReturn(List.of());

    hybridQuoteService.refreshAllMxnPortfolios();

    verify(databursatil, never()).getQuotes(any(), any());
  }
}
