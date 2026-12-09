package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider;
import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider.DailyClose;
import com.mx.cryptomonitor.portfolio.application.port.out.PriceHistoryCachePort;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.PriceSource;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.QuotedPrice;
import com.mx.cryptomonitor.portfolio.application.service.DailyPriceHistoryStore;
import com.mx.cryptomonitor.portfolio.application.service.DailyPriceStoreWriter;
import com.mx.cryptomonitor.portfolio.application.service.PriceListing;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataRateLimitException;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceBarEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceBarId;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageId;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;
import com.mx.cryptomonitor.portfolio.domain.repository.DailyPriceBarRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.DailyPriceCoverageRepository;

/**
 * Almacén de cierres diarios (ADR-0034 rev. 2) con repositorios en memoria. Hoy es domingo
 * 2026-11-22: la última sesión terminada es el viernes 20.
 */
class DailyPriceHistoryStoreTest {

  private static final PriceListing BIMBOA = new PriceListing("MX", "BIMBOA", "MXN", "XMEX");
  private static final PriceListing WETO = new PriceListing("US", "WETO", "USD", null);
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 20);
  private static final Clock NOW =
      Clock.fixed(Instant.parse("2026-11-22T18:00:00Z"), ZoneOffset.UTC);

  private final Map<DailyPriceBarId, DailyPriceBarEntity> barTable = new HashMap<>();
  private final Map<DailyPriceCoverageId, DailyPriceCoverageEntity> coverageTable = new HashMap<>();
  private final DailyPriceBarRepository bars = mock(DailyPriceBarRepository.class);
  private final DailyPriceCoverageRepository coverages = mock(DailyPriceCoverageRepository.class);
  private final TradingSessionQueryPort sessions = mock(TradingSessionQueryPort.class);
  private final StockSplitPort splits = mock(StockSplitPort.class);
  private final PriceHistoryCachePort locks = mock(PriceHistoryCachePort.class);
  private final CurrentAssetPriceResolver livePrices = mock(CurrentAssetPriceResolver.class);
  private final FxRateHistoryPort fxRates = mock(FxRateHistoryPort.class);
  private final DailyCloseProvider databursatil = provider("DATABURSATIL", "MX", true);
  private final DailyCloseProvider eodhd = provider("EODHD", "US", false);
  private final DailyCloseProvider massive = provider("MASSIVE", "US", false);

  private DailyPriceHistoryStore store;

  @BeforeEach
  void setUp() {
    when(bars.findByMarketAndSymbolAndBarDateBetweenOrderByBarDateAsc(
            anyString(), anyString(), any(), any()))
        .thenAnswer(
            inv ->
                barTable.values().stream()
                    .filter(b -> b.getMarket().equals(inv.getArgument(0)))
                    .filter(b -> b.getSymbol().equals(inv.getArgument(1)))
                    .filter(b -> !b.getBarDate().isBefore(inv.getArgument(2)))
                    .filter(b -> !b.getBarDate().isAfter(inv.getArgument(3)))
                    .sorted(Comparator.comparing(DailyPriceBarEntity::getBarDate))
                    .toList());
    when(bars.saveAll(anyList()))
        .thenAnswer(
            inv -> {
              List<DailyPriceBarEntity> saved = inv.getArgument(0);
              saved.forEach(
                  b ->
                      barTable.put(
                          new DailyPriceBarId(b.getMarket(), b.getSymbol(), b.getBarDate()), b));
              return saved;
            });
    when(coverages.findById(any()))
        .thenAnswer(inv -> Optional.ofNullable(coverageTable.get(inv.getArgument(0))));
    when(coverages.save(any()))
        .thenAnswer(
            inv -> {
              DailyPriceCoverageEntity c = inv.getArgument(0);
              coverageTable.put(new DailyPriceCoverageId(c.getMarket(), c.getSymbol()), c);
              return c;
            });
    when(sessions.lastCompletedSession(anyString())).thenReturn(Optional.of(FRIDAY));
    when(sessions.tradingToday(anyString())).thenReturn(Optional.empty());
    when(splits.splitsFor(anyString())).thenReturn(List.of());
    when(locks.acquireLoadLock(any(), anyString(), anyString(), any())).thenReturn(true);

    DailyPriceStoreWriter writer = new DailyPriceStoreWriter(bars, coverages, NOW);
    store =
        new DailyPriceHistoryStore(
            bars,
            coverages,
            writer,
            List.of(databursatil, eodhd, massive),
            sessions,
            splits,
            locks,
            livePrices,
            fxRates,
            NOW,
            Duration.ofDays(30),
            Duration.ofHours(1));
  }

  @Test
  void firstViewDownloadsTheRangeOnceAndThenServesItFromTheDatabase() {
    givenCloses(databursatil, close("2026-08-28", "58.87"), close("2026-11-20", "71.78"));

    List<PricePoint> first = store.series(BIMBOA, LocalDate.of(2026, 8, 22));
    List<PricePoint> second = store.series(BIMBOA, LocalDate.of(2026, 9, 1));

    assertThat(first).extracting(PricePoint::price).containsExactly(bd("58.87"), bd("71.78"));
    assertThat(second).extracting(PricePoint::price).containsExactly(bd("71.78"));
    verify(databursatil).fetchDailyCloses("MX", "BIMBOA", LocalDate.of(2026, 8, 22), FRIDAY);
    verify(databursatil, org.mockito.Mockito.times(1))
        .fetchDailyCloses(anyString(), anyString(), any(), any());
    assertThat(coverage(BIMBOA).getCoveredFrom()).isEqualTo(LocalDate.of(2026, 8, 22));
    assertThat(coverage(BIMBOA).getCoveredTo()).isEqualTo(FRIDAY);
  }

  @Test
  void aBmvHolidayBarIsStoredButNotServed() {
    when(sessions.isClosedDay("MX", LocalDate.of(2026, 11, 16))).thenReturn(true);
    givenCloses(
        databursatil,
        close("2026-11-13", "70.20"),
        close("2026-11-16", "70.20"),
        close("2026-11-17", "71.75"),
        close("2026-11-20", "71.78"));

    List<PricePoint> series = store.series(BIMBOA, LocalDate.of(2026, 11, 13));

    assertThat(series)
        .extracting(PricePoint::price)
        .containsExactly(bd("70.20"), bd("71.75"), bd("71.78"));
    assertThat(barTable)
        .containsKey(new DailyPriceBarId("MX", "BIMBOA", LocalDate.of(2026, 11, 16)));
    assertThat(coverage(BIMBOA).getCoveredTo()).isEqualTo(FRIDAY);
  }

  @Test
  void aCalendarCorrectionBringsTheRealSessionBackWithoutDownloadingAgain() {
    // FMP marcaba el 5 de mayo de 2015 como festivo; Banxico demostró que hubo sesión.
    LocalDate mayFifth = LocalDate.of(2015, 5, 5);
    when(sessions.lastCompletedSession("MX")).thenReturn(Optional.of(LocalDate.of(2015, 5, 8)));
    when(sessions.isClosedDay("MX", mayFifth)).thenReturn(true);
    givenCloses(
        databursatil,
        close("2015-05-04", "30.10"),
        close("2015-05-05", "30.55"),
        close("2015-05-06", "30.40"),
        // Hasta la última sesión terminada: así la cobertura queda completa y no se vuelve a pedir.
        close("2015-05-08", "30.60"));

    assertThat(store.series(BIMBOA, LocalDate.of(2015, 5, 4)))
        .extracting(PricePoint::price)
        .containsExactly(bd("30.10"), bd("30.40"), bd("30.60"));

    when(sessions.isClosedDay("MX", mayFifth)).thenReturn(false);

    assertThat(store.series(BIMBOA, LocalDate.of(2015, 5, 4)))
        .extracting(PricePoint::price)
        .containsExactly(bd("30.10"), bd("30.55"), bd("30.40"), bd("30.60"));
    verify(databursatil, org.mockito.Mockito.times(1))
        .fetchDailyCloses(anyString(), anyString(), any(), any());
  }

  @Test
  void weekendWithCoverageUpToFridayCallsNobody() {
    givenCoverage(BIMBOA, "2026-08-22", "2026-11-20");

    store.series(BIMBOA, LocalDate.of(2026, 8, 22));

    verify(databursatil, never()).fetchDailyCloses(anyString(), anyString(), any(), any());
  }

  @Test
  void unpublishedCloseDoesNotAdvanceTheCoverage() {
    givenCoverage(WETO, "2026-08-01", "2026-11-19");
    givenCloses(eodhd);

    store.series(WETO, LocalDate.of(2026, 8, 1));

    verify(eodhd).fetchDailyCloses("US", "WETO", FRIDAY, FRIDAY);
    assertThat(coverage(WETO).getCoveredTo()).isEqualTo(LocalDate.of(2026, 11, 19));
  }

  @Test
  void whenNoProviderHasOlderDataTheFloorIsRecordedInsteadOfCoveringTheRequestedStart() {
    givenCoverage(WETO, "2026-08-01", "2026-11-20");
    givenCloses(eodhd);
    givenCloses(massive);

    store.series(WETO, LocalDate.of(2026, 1, 1));
    store.series(WETO, LocalDate.of(2026, 1, 1));

    verify(eodhd, org.mockito.Mockito.times(1))
        .fetchDailyCloses("US", "WETO", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 7, 31));
    verify(massive, org.mockito.Mockito.times(1))
        .fetchDailyCloses("US", "WETO", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 7, 31));
    assertThat(coverage(WETO).getCoveredFrom()).isEqualTo(LocalDate.of(2026, 8, 1));
    assertThat(coverage(WETO).getHistoryFloor()).isEqualTo(LocalDate.of(2026, 8, 1));
  }

  @Test
  void aProviderWithLessHistoryLeavesTheOlderYearsToTheNextOne() {
    // EODHD gratuito da un año; lo anterior lo completa Massive.
    givenCloses(eodhd, close("2025-11-24", "1.10"), close("2026-11-20", "0.16"));
    givenCloses(massive, close("2024-11-22", "2.50"), close("2025-11-21", "1.12"));

    store.series(WETO, LocalDate.of(2024, 11, 22));

    verify(massive)
        .fetchDailyCloses("US", "WETO", LocalDate.of(2024, 11, 22), LocalDate.of(2025, 11, 23));
    assertThat(barTable.values())
        .extracting(DailyPriceBarEntity::getProvider)
        .containsExactlyInAnyOrder("EODHD", "EODHD", "MASSIVE", "MASSIVE");
    assertThat(coverage(WETO).getCoveredFrom()).isEqualTo(LocalDate.of(2024, 11, 22));
    assertThat(coverage(WETO).getHistoryFloor()).isNull();
  }

  @Test
  void whenEveryProviderStopsShortTheCoverageStartsAtTheFirstRealBar() {
    givenCloses(eodhd, close("2025-11-24", "1.10"), close("2026-11-20", "0.16"));
    givenCloses(massive);

    store.series(WETO, LocalDate.of(2020, 1, 2));

    assertThat(coverage(WETO).getCoveredFrom()).isEqualTo(LocalDate.of(2025, 11, 24));
    assertThat(coverage(WETO).getHistoryFloor()).isEqualTo(LocalDate.of(2025, 11, 24));
    assertThat(coverage(WETO).getHeadCheckedAt()).isEqualTo(OffsetDateTime.now(NOW));
  }

  @Test
  void aFailedProviderLeavesTheStartPendingAndItIsRetriedAfterAnHour() {
    givenCloses(eodhd, close("2025-11-24", "1.10"), close("2026-11-20", "0.16"));
    when(massive.fetchDailyCloses(anyString(), anyString(), any(), any()))
        .thenThrow(new MarketDataRateLimitException("cuota"));

    store.series(WETO, LocalDate.of(2020, 1, 2));
    store.series(WETO, LocalDate.of(2020, 1, 2));

    assertThat(coverage(WETO).getCoveredFrom()).isEqualTo(LocalDate.of(2025, 11, 24));
    assertThat(coverage(WETO).getHistoryFloor()).isNull();
    verify(massive, org.mockito.Mockito.times(1))
        .fetchDailyCloses(anyString(), anyString(), any(), any());

    coverage(WETO).setHeadCheckedAt(OffsetDateTime.now(NOW).minusHours(2));
    store.series(WETO, LocalDate.of(2020, 1, 2));

    verify(eodhd)
        .fetchDailyCloses("US", "WETO", LocalDate.of(2020, 1, 2), LocalDate.of(2025, 11, 23));
  }

  @Test
  void aKnownFloorIsCheckedAgainAfterThirtyDays() {
    givenCoverage(WETO, "2025-11-24", "2026-11-20");
    coverage(WETO).setHistoryFloor(LocalDate.of(2025, 11, 24));
    coverage(WETO).setHeadCheckedAt(OffsetDateTime.now(NOW).minusDays(10));

    store.series(WETO, LocalDate.of(2020, 1, 2));
    verify(eodhd, never()).fetchDailyCloses(anyString(), anyString(), any(), any());

    coverage(WETO).setHeadCheckedAt(OffsetDateTime.now(NOW).minusDays(31));
    store.series(WETO, LocalDate.of(2020, 1, 2));
    verify(eodhd)
        .fetchDailyCloses("US", "WETO", LocalDate.of(2020, 1, 2), LocalDate.of(2025, 11, 23));
  }

  @Test
  void failingProviderFallsBackToTheNextOne() {
    when(eodhd.fetchDailyCloses(anyString(), anyString(), any(), any()))
        .thenThrow(new MarketDataRateLimitException("cuota diaria"));
    givenCloses(massive, close("2026-11-20", "0.3132"));

    List<PricePoint> series = store.series(WETO, LocalDate.of(2026, 11, 16));

    assertThat(series).extracting(PricePoint::price).containsExactly(bd("0.3132"));
    assertThat(barTable.values()).extracting(DailyPriceBarEntity::getProvider).contains("MASSIVE");
  }

  @Test
  void whenEveryProviderFailsTheCoverageStaysAndStoredClosesAreServed() {
    givenCoverage(WETO, "2026-11-02", "2026-11-19");
    barTable.put(
        new DailyPriceBarId("US", "WETO", LocalDate.of(2026, 11, 19)),
        bar(WETO, "2026-11-19", "0.30"));
    when(eodhd.fetchDailyCloses(anyString(), anyString(), any(), any()))
        .thenThrow(new MarketDataRateLimitException("x"));
    when(massive.fetchDailyCloses(anyString(), anyString(), any(), any()))
        .thenThrow(new MarketDataRateLimitException("x"));

    List<PricePoint> series = store.series(WETO, LocalDate.of(2026, 11, 2));

    assertThat(series).extracting(PricePoint::price).containsExactly(bd("0.30"));
    assertThat(coverage(WETO).getCoveredTo()).isEqualTo(LocalDate.of(2026, 11, 19));
  }

  @Test
  void splitAdjustedCloseIsStoredRawAndServedAdjusted() {
    PriceListing nvda = new PriceListing("MX", "NVDA", "MXN", "XMEX");
    when(splits.splitsFor("NVDA"))
        .thenReturn(List.of(new StockSplitData("NVDA", LocalDate.of(2024, 6, 10), bd("10"))));
    when(sessions.lastCompletedSession("MX")).thenReturn(Optional.of(LocalDate.of(2024, 6, 10)));
    givenCloses(databursatil, close("2024-06-07", "2207.68"), close("2024-06-10", "2230.27"));

    List<PricePoint> series = store.series(nvda, LocalDate.of(2024, 6, 7));

    DailyPriceBarEntity stored =
        barTable.get(new DailyPriceBarId("MX", "NVDA", LocalDate.of(2024, 6, 7)));
    assertThat(stored.getClose()).isEqualByComparingTo("22076.80");
    assertThat(series.getFirst().price()).isEqualByComparingTo("2207.68");
    assertThat(series.get(1).price()).isEqualByComparingTo("2230.27");
  }

  @Test
  void openSessionAddsTodaysLivePrice() {
    givenCoverage(BIMBOA, "2026-11-16", "2026-11-20");
    when(sessions.tradingToday("MX")).thenReturn(Optional.of(LocalDate.of(2026, 11, 23)));
    when(livePrices.currentQuote(eq("BIMBOA"), eq("STOCK"), eq("XMEX"), any()))
        .thenReturn(Optional.of(new QuotedPrice(bd("72.10"), "MXN", PriceSource.LISTING)));

    List<PricePoint> series = store.series(BIMBOA, LocalDate.of(2026, 11, 16));

    assertThat(series.getLast())
        .isEqualTo(new PricePoint(Instant.parse("2026-11-23T00:00:00Z"), bd("72.10")));
  }

  @Test
  void anotherInstanceDownloadingMeansServingWhatIsStored() {
    when(locks.acquireLoadLock(any(), anyString(), anyString(), any())).thenReturn(false);

    assertThat(store.series(BIMBOA, LocalDate.of(2026, 11, 16))).isEmpty();
    verify(databursatil, never()).fetchDailyCloses(anyString(), anyString(), any(), any());
  }

  @Test
  void aBurstOfPurchasePrewarmsDownloadsOnceWithoutAskingForTodaysPrice() {
    // D11: una importación masiva publica un evento por operación del mismo símbolo.
    givenCloses(databursatil, close("2026-11-02", "70.10"), close("2026-11-20", "71.78"));

    store.prewarm(BIMBOA, LocalDate.of(2026, 11, 2));
    store.prewarm(BIMBOA, LocalDate.of(2026, 11, 2));
    store.prewarm(BIMBOA, LocalDate.of(2026, 11, 10));

    verify(databursatil, org.mockito.Mockito.times(1))
        .fetchDailyCloses(anyString(), anyString(), any(), any());
    assertThat(coverage(BIMBOA).getCoveredFrom()).isEqualTo(LocalDate.of(2026, 11, 2));
    assertThat(coverage(BIMBOA).getCoveredTo()).isEqualTo(FRIDAY);
    org.mockito.Mockito.verifyNoInteractions(livePrices);
  }

  @Test
  void aPurchaseFromTodayHasNothingToPrewarmYet() {
    store.prewarm(BIMBOA, LocalDate.of(2026, 11, 23));

    verify(databursatil, never()).fetchDailyCloses(anyString(), anyString(), any(), any());
  }

  /** FIX reales de Banxico: 19.0270 el 19-nov y 19.0228 el 20-nov de 2026. */
  @Test
  void totalChartGetsBmvClosesInDollarsWithTheFixOfEachDay() {
    givenCoverage(BIMBOA, "2026-11-19", "2026-11-20");
    barTable.put(
        new DailyPriceBarId("MX", "BIMBOA", LocalDate.of(2026, 11, 19)),
        bar(BIMBOA, "2026-11-19", "71.00"));
    barTable.put(
        new DailyPriceBarId("MX", "BIMBOA", LocalDate.of(2026, 11, 20)),
        bar(BIMBOA, "2026-11-20", "71.78"));
    when(fxRates.usdMxnRatesBetween(LocalDate.of(2026, 11, 19), LocalDate.of(2026, 11, 20)))
        .thenReturn(
            new TreeMap<>(
                Map.of(
                    LocalDate.of(2026, 11, 19), bd("19.0270"),
                    LocalDate.of(2026, 11, 20), bd("19.0228"))));

    List<PricePoint> usd = store.seriesInUsd(BIMBOA, LocalDate.of(2026, 11, 19));

    assertThat(usd.get(0).price()).isEqualByComparingTo("3.73153939");
    assertThat(usd.get(1).price()).isEqualByComparingTo("3.77336670");
  }

  @Test
  void usClosesAreAlreadyInDollars() {
    givenCoverage(WETO, "2026-11-20", "2026-11-20");
    barTable.put(
        new DailyPriceBarId("US", "WETO", LocalDate.of(2026, 11, 20)),
        bar(WETO, "2026-11-20", "0.1584"));

    assertThat(store.seriesInUsd(WETO, LocalDate.of(2026, 11, 20)))
        .extracting(PricePoint::price)
        .containsExactly(bd("0.1584"));
    org.mockito.Mockito.verifyNoInteractions(fxRates);
  }

  @Test
  void dayWithoutExchangeRateIsLeftOutOfTheTotal() {
    givenCoverage(BIMBOA, "2026-11-20", "2026-11-20");
    barTable.put(
        new DailyPriceBarId("MX", "BIMBOA", LocalDate.of(2026, 11, 20)),
        bar(BIMBOA, "2026-11-20", "71.78"));
    when(fxRates.usdMxnRatesBetween(any(), any())).thenReturn(new TreeMap<>());

    assertThat(store.seriesInUsd(BIMBOA, LocalDate.of(2026, 11, 20))).isEmpty();
  }

  private void givenCloses(DailyCloseProvider provider, DailyClose... closes) {
    when(provider.fetchDailyCloses(anyString(), anyString(), any(), any()))
        .thenReturn(new ArrayList<>(List.of(closes)));
  }

  private void givenCoverage(PriceListing listing, String from, String to) {
    coverageTable.put(
        new DailyPriceCoverageId(listing.market(), listing.symbol()),
        DailyPriceCoverageEntity.builder()
            .market(listing.market())
            .symbol(listing.symbol())
            .coveredFrom(LocalDate.parse(from))
            .coveredTo(LocalDate.parse(to))
            .version(0L)
            .build());
  }

  private DailyPriceCoverageEntity coverage(PriceListing listing) {
    return coverageTable.get(new DailyPriceCoverageId(listing.market(), listing.symbol()));
  }

  private static DailyCloseProvider provider(String name, String market, boolean adjusted) {
    DailyCloseProvider provider = mock(DailyCloseProvider.class);
    when(provider.name()).thenReturn(name);
    when(provider.supports(market)).thenReturn(true);
    when(provider.splitAdjusted(market)).thenReturn(adjusted);
    return provider;
  }

  private static DailyPriceBarEntity bar(PriceListing listing, String date, String close) {
    return DailyPriceBarEntity.builder()
        .market(listing.market())
        .symbol(listing.symbol())
        .barDate(LocalDate.parse(date))
        .close(bd(close))
        .currency(listing.currency())
        .provider("TEST")
        .build();
  }

  private static DailyClose close(String date, String price) {
    return new DailyClose(LocalDate.parse(date), bd(price));
  }

  private static BigDecimal bd(String value) {
    return new BigDecimal(value);
  }
}
