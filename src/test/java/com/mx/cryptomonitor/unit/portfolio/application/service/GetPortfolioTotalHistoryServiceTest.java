package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.portfolio.application.port.out.MarketPriceHistoryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioAssetUniversePort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioAssetUniversePort.PortfolioAssetReference;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.CurrencyConverter;
import com.mx.cryptomonitor.portfolio.application.service.DailyPriceHistoryStore;
import com.mx.cryptomonitor.portfolio.application.service.GetPortfolioTotalHistoryService;
import com.mx.cryptomonitor.portfolio.application.service.PriceListing;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataServerException;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;
import com.mx.cryptomonitor.portfolio.domain.model.ChartResolution;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioHistoryResult;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;

class GetPortfolioTotalHistoryServiceTest {

  private final TransactionHistoryPort transactionHistoryPort =
      org.mockito.Mockito.mock(TransactionHistoryPort.class);
  private final MarketPriceHistoryPort marketPriceHistoryPort =
      org.mockito.Mockito.mock(MarketPriceHistoryPort.class);
  private final PortfolioAssetUniversePort portfolioAssetUniversePort =
      org.mockito.Mockito.mock(PortfolioAssetUniversePort.class);
  private final FxRateHistoryPort fxRateHistoryPort =
      org.mockito.Mockito.mock(FxRateHistoryPort.class);
  private final GetPortfolioTotalHistoryService service =
      new GetPortfolioTotalHistoryService(
          transactionHistoryPort,
          marketPriceHistoryPort,
          portfolioAssetUniversePort,
          fxRateHistoryPort);

  @Test
  void returnsZeroSeriesForKnownPortfolioAssetWithoutTransactionsWhenPricesExist() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId)).thenReturn(List.of());
    when(portfolioAssetUniversePort.getAssetsByUser(userId))
        .thenReturn(List.of(new PortfolioAssetReference(AssetType.CRYPTO, "BTC")));
    // Return two price points within the actual requested range
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.CRYPTO), eq("BTC"), any(ChartResolution.class)))
        .thenAnswer(
            inv -> {
              ChartResolution cr = inv.getArgument(2);
              long startSec = cr.start().getEpochSecond() - (cr.start().getEpochSecond() % 86400L);
              return List.of(
                  new PricePoint(Instant.ofEpochSecond(startSec), new BigDecimal("100.00")),
                  new PricePoint(
                      Instant.ofEpochSecond(startSec + 86400), new BigDecimal("110.00")));
            });

    PortfolioHistoryResult result = service.getTotalHistory(userId, "30d", "CRYPTO");

    // With no transactions, holdings = 0, so every value must be zero
    assertThat(result.series()).isNotEmpty();
    result.series().forEach(p -> assertThat(p.value()).isEqualByComparingTo(BigDecimal.ZERO));
  }

  @Test
  void returnsEmptySeriesForKnownPortfolioAssetWithoutTransactionsWhenPricesAreMissing() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId)).thenReturn(List.of());
    when(portfolioAssetUniversePort.getAssetsByUser(userId))
        .thenReturn(List.of(new PortfolioAssetReference(AssetType.CRYPTO, "BTC")));
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.CRYPTO), eq("BTC"), any(ChartResolution.class)))
        .thenReturn(List.of());

    assertThat(service.getTotalHistory(userId, "30d", "CRYPTO").series()).isEmpty();
  }

  @Test
  void skipsAssetWhoseProviderFailsAndMarksResponsePartial() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId)).thenReturn(List.of());
    when(portfolioAssetUniversePort.getAssetsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioAssetReference(AssetType.CRYPTO, "HYPE"),
                new PortfolioAssetReference(AssetType.STOCK, "CRCL")));

    // HYPE (cripto): el proveedor falla -> no debe tumbar toda la gráfica.
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.CRYPTO), eq("HYPE"), any(ChartResolution.class)))
        .thenThrow(new MarketDataServerException("{\"status\":404,\"error\":\"Not Found\"}"));
    // CRCL (stock): responde con datos.
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.STOCK), eq("CRCL"), any(ChartResolution.class)))
        .thenAnswer(
            inv -> {
              ChartResolution cr = inv.getArgument(2);
              long startSec = cr.start().getEpochSecond() - (cr.start().getEpochSecond() % 86400L);
              return List.of(
                  new PricePoint(Instant.ofEpochSecond(startSec), new BigDecimal("100.00")),
                  new PricePoint(
                      Instant.ofEpochSecond(startSec + 86400), new BigDecimal("110.00")));
            });

    PortfolioHistoryResult result = service.getTotalHistory(userId, "1M", "CRYPTO,STOCK");

    // Sin 502: se omite HYPE, se conserva CRCL y se marca la respuesta como parcial.
    assertThat(result.partial()).isTrue();
    assertThat(result.unavailableSymbols()).containsExactly("HYPE");
    assertThat(result.series()).isNotEmpty();
  }

  @Test
  void normalizesMxnBuyCostToUsdBaseInReturnMetrics() {
    UUID userId = UUID.randomUUID();
    OffsetDateTime buyDate = OffsetDateTime.now(ZoneOffset.UTC).minusDays(10);
    PortfolioTransactionSnapshot mxnBuy =
        new PortfolioTransactionSnapshot(
            "MELI",
            "STOCK",
            "BUY",
            null,
            new BigDecimal("1"),
            new BigDecimal("31562.38"),
            new BigDecimal("31562.38"),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            buyDate,
            "MXN");
    when(transactionHistoryPort.getTransactionsByUser(userId)).thenReturn(List.of(mxnBuy));
    when(portfolioAssetUniversePort.getAssetsByUser(userId)).thenReturn(List.of());
    when(fxRateHistoryPort.usdMxnRateOn(any())).thenReturn(Optional.of(new BigDecimal("17.5147")));
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.STOCK), eq("MELI"), any(ChartResolution.class)))
        .thenAnswer(
            inv -> {
              ChartResolution cr = inv.getArgument(2);
              long startSec = cr.start().getEpochSecond() - (cr.start().getEpochSecond() % 86400L);
              return List.of(
                  new PricePoint(Instant.ofEpochSecond(startSec), new BigDecimal("1801.22")),
                  new PricePoint(
                      Instant.ofEpochSecond(startSec + 86400), new BigDecimal("1801.22")));
            });

    PortfolioHistoryResult result = service.getTotalHistory(userId, "30d", "STOCK");

    assertThat(result.returnMetrics()).isNotNull();
    // 31562.38 MXN / 17.5147 = 1802.05 USD (base), no el monto crudo en pesos.
    assertThat(result.returnMetrics().totalInvested())
        .isEqualByComparingTo(new BigDecimal("1802.05"));
  }

  @Test
  void adjustsPreSplitQuantityInTotalSeriesForReverseSplit() {
    StockSplitPort splits = org.mockito.Mockito.mock(StockSplitPort.class);
    when(splits.splitsFor("WETO"))
        .thenReturn(
            List.of(
                new StockSplitData(
                    "WETO", java.time.LocalDate.of(2026, 8, 3), new BigDecimal("0.01"))));
    GetPortfolioTotalHistoryService serviceWithSplits =
        new GetPortfolioTotalHistoryService(
            transactionHistoryPort,
            marketPriceHistoryPort,
            portfolioAssetUniversePort,
            fxRateHistoryPort,
            splits);

    UUID userId = UUID.randomUUID();
    PortfolioTransactionSnapshot preSplitBuy =
        new PortfolioTransactionSnapshot(
            "WETO",
            "STOCK",
            "BUY",
            null,
            new BigDecimal("100"),
            new BigDecimal("50.00"),
            new BigDecimal("0.50"),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            OffsetDateTime.of(2026, 7, 31, 14, 30, 0, 0, ZoneOffset.UTC),
            "USD");
    when(transactionHistoryPort.getTransactionsByUser(userId)).thenReturn(List.of(preSplitBuy));
    when(portfolioAssetUniversePort.getAssetsByUser(userId)).thenReturn(List.of());
    // Feed historico ya ajustado (adjusted=true): precios en terminos post-split.
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.STOCK), eq("WETO"), any(ChartResolution.class)))
        .thenAnswer(
            inv -> {
              ChartResolution cr = inv.getArgument(2);
              long startSec = cr.start().getEpochSecond() - (cr.start().getEpochSecond() % 86400L);
              return List.of(
                  new PricePoint(Instant.ofEpochSecond(startSec), new BigDecimal("50.00")),
                  new PricePoint(Instant.ofEpochSecond(startSec + 86400), new BigDecimal("45.00")));
            });

    PortfolioHistoryResult result = serviceWithSplits.getTotalHistory(userId, "ALL", "STOCK");

    // Cantidad post-split 100 x 0.01 = 1 => valor maximo 50, NO el pico ~5000 (qty cruda).
    assertThat(result.series()).isNotEmpty();
    assertThat(result.series())
        .allSatisfy(point -> assertThat(point.value()).isLessThan(new BigDecimal("1000")));
    BigDecimal maxValue =
        result.series().stream()
            .map(point -> point.value())
            .max(BigDecimal::compareTo)
            .orElseThrow();
    assertThat(maxValue).isEqualByComparingTo("50.00");
  }

  /** ADR-0034 F2: BIMBOA, comprada en la BMV, entra al total en dólares desde el almacén. */
  @Test
  void bmvPositionEntersTheTotalInDollarsFromTheDailyStore() {
    DailyPriceHistoryStore store = org.mockito.Mockito.mock(DailyPriceHistoryStore.class);
    GetPortfolioTotalHistoryService withStore =
        new GetPortfolioTotalHistoryService(
            transactionHistoryPort,
            marketPriceHistoryPort,
            portfolioAssetUniversePort,
            fxRateHistoryPort,
            symbol -> List.of(),
            store);
    UUID userId = UUID.randomUUID();
    Instant buyDay =
        Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).minusSeconds(10 * 86400L);
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(List.of(bmvBuy("BIMBOA", buyDay, "XMEX")));
    when(portfolioAssetUniversePort.getAssetsByUser(userId)).thenReturn(List.of());
    when(store.seriesInUsd(eq(new PriceListing("MX", "BIMBOA", "MXN", "XMEX")), any()))
        .thenReturn(
            List.of(new PricePoint(buyDay.plusSeconds(86400L), new BigDecimal("3.77336670"))));

    PortfolioHistoryResult result = withStore.getTotalHistory(userId, "1M", "STOCK");

    // 15 títulos × 71.78 MXN / 19.0228 = 56.60 USD.
    assertThat(result.series())
        .anySatisfy(p -> assertThat(p.value()).isEqualByComparingTo("56.60"));
    org.mockito.Mockito.verifyNoInteractions(marketPriceHistoryPort);
  }

  @Test
  void withoutStoreTheTotalKeepsTheProviderChain() {
    UUID userId = UUID.randomUUID();
    Instant buyDay =
        Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).minusSeconds(10 * 86400L);
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(List.of(bmvBuy("WETO", buyDay, "XNAS")));
    when(portfolioAssetUniversePort.getAssetsByUser(userId)).thenReturn(List.of());
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.STOCK), eq("WETO"), any(ChartResolution.class)))
        .thenReturn(List.of());

    service.getTotalHistory(userId, "1M", "STOCK");

    org.mockito.Mockito.verify(marketPriceHistoryPort)
        .getPriceHistory(eq(AssetType.STOCK), eq("WETO"), any(ChartResolution.class));
  }

  /**
   * ADR-0044, el caso del dueño: BIMBOA comprada en pesos y WETO en dólares, con moneda base MXN.
   * FIX de 20.00 el día de las compras y de 19.00 el día del punto.
   */
  @Test
  void withMxnBaseThePesoPositionIsNotConvertedAndTheDollarOneIsAtEachDaysFix() {
    DailyPriceHistoryStore store = org.mockito.Mockito.mock(DailyPriceHistoryStore.class);
    GetPortfolioTotalHistoryService withStore = mxnBaseService(store, "18.00");
    UUID userId = UUID.randomUUID();
    Instant buyDay =
        Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).minusSeconds(10 * 86400L);
    Instant pointDay = buyDay.plusSeconds(86400L);
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(List.of(bmvBuy("BIMBOA", buyDay, "XMEX"), bmvBuy("WETO", buyDay, "XNAS")));
    when(portfolioAssetUniversePort.getAssetsByUser(userId)).thenReturn(List.of());
    when(fxRateHistoryPort.usdMxnRateOn(any())).thenReturn(Optional.of(new BigDecimal("20.00")));
    when(fxRateHistoryPort.usdMxnRatesBetween(any(), any()))
        .thenReturn(
            new TreeMap<>(
                java.util.Map.of(
                    utcDate(buyDay), new BigDecimal("20.00"),
                    utcDate(pointDay), new BigDecimal("19.00"))));
    when(store.series(eq(new PriceListing("MX", "BIMBOA", "MXN", "XMEX")), any()))
        .thenReturn(List.of(new PricePoint(pointDay, new BigDecimal("71.78"))));
    // En 1M EUA es intradía y sale de la cadena de proveedores, en dólares.
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.STOCK), eq("WETO"), any(ChartResolution.class)))
        .thenReturn(List.of(new PricePoint(pointDay, new BigDecimal("0.20"))));

    PortfolioHistoryResult result = withStore.getTotalHistory(userId, "1M", "STOCK", "MXN");

    // Costo: 887.70 MXN tal cual + 1.65 USD × 20.00 = 920.70 MXN.
    assertThat(result.returnMetrics().totalInvested()).isEqualByComparingTo("920.70");
    // Valor del día: 15 × 71.78 MXN + 15 × 0.20 USD × 19.00 = 1,076.70 + 57.00 = 1,133.70 MXN.
    assertThat(result.series())
        .anySatisfy(p -> assertThat(p.value()).isEqualByComparingTo("1133.70"));
    org.mockito.Mockito.verify(store, org.mockito.Mockito.never()).seriesInUsd(any(), any());
  }

  @Test
  void withMxnBaseTodaysPointUsesTodaysRateLikeTheBalanceCard() {
    GetPortfolioTotalHistoryService mxn = mxnBaseService(null, "18.00");
    UUID userId = UUID.randomUUID();
    Instant today = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS);
    Instant buyDay = today.minusSeconds(10 * 86400L);
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(List.of(bmvBuy("WETO", buyDay, "XNAS")));
    when(portfolioAssetUniversePort.getAssetsByUser(userId)).thenReturn(List.of());
    when(fxRateHistoryPort.usdMxnRateOn(any())).thenReturn(Optional.of(new BigDecimal("20.00")));
    when(fxRateHistoryPort.usdMxnRatesBetween(any(), any()))
        .thenReturn(new TreeMap<>(java.util.Map.of(utcDate(buyDay), new BigDecimal("20.00"))));
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.STOCK), eq("WETO"), any(ChartResolution.class)))
        .thenReturn(List.of(new PricePoint(today, new BigDecimal("0.20"))));

    PortfolioHistoryResult result = mxn.getTotalHistory(userId, "1M", "STOCK", "MXN");

    // 15 × 0.20 USD × 18.00 (hoy), no el FIX de 20.00 del último día publicado.
    assertThat(result.series())
        .anySatisfy(p -> assertThat(p.value()).isEqualByComparingTo("54.00"));
  }

  @Test
  void withMxnBaseTheProviderChainIsConvertedFromDollars() {
    GetPortfolioTotalHistoryService mxn = mxnBaseService(null, "18.00");
    UUID userId = UUID.randomUUID();
    Instant buyDay =
        Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).minusSeconds(10 * 86400L);
    Instant pointDay = buyDay.plusSeconds(86400L);
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(List.of(bmvBuy("WETO", buyDay, "XNAS")));
    when(portfolioAssetUniversePort.getAssetsByUser(userId)).thenReturn(List.of());
    when(fxRateHistoryPort.usdMxnRateOn(any())).thenReturn(Optional.of(new BigDecimal("20.00")));
    when(fxRateHistoryPort.usdMxnRatesBetween(any(), any()))
        .thenReturn(new TreeMap<>(java.util.Map.of(utcDate(buyDay), new BigDecimal("19.50"))));
    when(marketPriceHistoryPort.getPriceHistory(
            eq(AssetType.STOCK), eq("WETO"), any(ChartResolution.class)))
        .thenReturn(List.of(new PricePoint(pointDay, new BigDecimal("0.20"))));

    PortfolioHistoryResult result = mxn.getTotalHistory(userId, "1M", "STOCK", "MXN");

    // Sin FIX propio del día del punto se usa el anterior: 15 × 0.20 × 19.50 = 58.50 MXN.
    assertThat(result.series())
        .anySatisfy(p -> assertThat(p.value()).isEqualByComparingTo("58.50"));
    assertThat(result.returnMetrics().totalInvested()).isEqualByComparingTo("33.00");
  }

  private GetPortfolioTotalHistoryService mxnBaseService(
      DailyPriceHistoryStore store, String todayRate) {
    CurrencyConverter converter = org.mockito.Mockito.mock(CurrencyConverter.class);
    when(converter.todayUsdMxnRate()).thenReturn(Optional.of(new BigDecimal(todayRate)));
    return new GetPortfolioTotalHistoryService(
        transactionHistoryPort,
        marketPriceHistoryPort,
        portfolioAssetUniversePort,
        fxRateHistoryPort,
        symbol -> List.of(),
        store,
        converter);
  }

  private static LocalDate utcDate(Instant instant) {
    return instant.atZone(ZoneOffset.UTC).toLocalDate();
  }

  private static PortfolioTransactionSnapshot bmvBuy(String symbol, Instant day, String mic) {
    boolean bmv = "XMEX".equals(mic);
    BigDecimal price = new BigDecimal(bmv ? "59.18" : "0.11");
    BigDecimal quantity = new BigDecimal("15");
    return new PortfolioTransactionSnapshot(
        symbol,
        "STOCK",
        "BUY",
        null,
        quantity,
        quantity.multiply(price),
        price,
        BigDecimal.ZERO,
        null,
        OffsetDateTime.ofInstant(day, ZoneOffset.UTC),
        bmv ? "MXN" : "USD",
        null,
        null,
        null,
        null,
        mic);
  }
}
