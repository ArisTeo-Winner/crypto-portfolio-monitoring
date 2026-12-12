package com.mx.cryptomonitor.unit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoHistoricalPricePoint;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoHistoricalPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoHistoricalPriceSeries;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioService;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

@ExtendWith(MockitoExtension.class)
class PortfolioServiceTest {

  @Mock private PortfolioEntryRepository portfolioEntryRepository;
  @Mock private MarketDataProvider marketDataProvider;
  @Mock private AssetPricePort assetPricePort;
  @Mock private CryptoHistoricalPricePort cryptoHistoricalPricePort;
  @Mock private AssetCatalogQueryPort assetCatalogQueryPort;
  @Mock private TransactionHistoryPort transactionHistoryPort;
  @Mock private FxRateHistoryPort fxRateHistoryPort;
  @Mock private StockSplitPort stockSplitPort;

  @Mock private FxRatePort fxRatePort;
  private PortfolioService portfolioService;

  @BeforeEach
  void wirePortfolioService() {
    portfolioService =
        new PortfolioService(
            portfolioEntryRepository,
            new CurrentAssetPriceResolver(
                assetPricePort, marketDataProvider, fxRatePort, Clock.systemUTC()),
            assetPricePort,
            cryptoHistoricalPricePort,
            assetCatalogQueryPort,
            transactionHistoryPort,
            fxRateHistoryPort,
            stockSplitPort);
  }

  @Test
  void shouldReturnPortfolioEntryByUserAndSymbol() {
    UUID userId = UUID.randomUUID();
    PortfolioEntry entry =
        PortfolioEntry.builder()
            .assetSymbol("ETH")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.0"))
            .totalInvested(new BigDecimal("2500.00"))
            .build();
    when(portfolioEntryRepository.findByUserIdAndAssetSymbol(userId, "ETH"))
        .thenReturn(List.of(entry));

    Optional<PortfolioEntry> result =
        portfolioService.getPortfolioEntryByUserAndSymbol(userId, "ETH");

    assertThat(result).contains(entry);
    verify(portfolioEntryRepository).findByUserIdAndAssetSymbol(userId, "ETH");
  }

  @Test
  void shouldRemoveStalePortfolioEntriesWithoutTransactions() {
    UUID userId = UUID.randomUUID();
    PortfolioEntry staleEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(userId)
            .assetSymbol("SOL")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("7"))
            .totalInvested(new BigDecimal("624.65"))
            .build();

    when(transactionHistoryPort.getTransactionsByUser(userId)).thenReturn(List.of());
    when(portfolioEntryRepository.findByUserId(userId)).thenReturn(List.of(staleEntry));

    portfolioService.reconcilePortfolio(userId);

    verify(portfolioEntryRepository).deleteAllInBatch(List.of(staleEntry));
  }

  @Test
  void shouldNotPersistProjectionWhenPortfolioStateIsAlreadyUpToDate() {
    UUID userId = UUID.randomUUID();
    PortfolioEntry entry =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(userId)
            .assetSymbol("ETH")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.0"))
            .totalInvested(new BigDecimal("2500.00"))
            .averagePricePerUnit(new BigDecimal("2500.00000000"))
            .lastTransactionPrice(new BigDecimal("2500.00"))
            .currentValue(new BigDecimal("2500.00"))
            .totalProfitLoss(BigDecimal.ZERO)
            .updatedAt(LocalDateTime.of(2026, 3, 26, 10, 0))
            .build();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "ETH",
                    "CRYPTO",
                    "BUY",
                    null,
                    BigDecimal.ONE,
                    new BigDecimal("2500.00"),
                    new BigDecimal("2500.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 3, 26, 10, 0, 0, 0, ZoneOffset.UTC))));
    when(portfolioEntryRepository.findByUserId(userId)).thenReturn(List.of(entry));
    when(assetPricePort.getCryptoPriceAmount("ETH"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("2500.00")));

    portfolioService.reconcilePortfolio(userId);

    verify(portfolioEntryRepository, never()).saveAll(anyList());
    verify(portfolioEntryRepository, never()).deleteAllInBatch(anyList());
  }

  @Test
  void shouldRetryReconcileWhenOptimisticLockOccursDuringProjectionUpdate() {
    UUID userId = UUID.randomUUID();
    PortfolioEntry staleEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(userId)
            .assetSymbol("ETH")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.0"))
            .totalInvested(new BigDecimal("2400.00"))
            .averagePricePerUnit(new BigDecimal("2400.00000000"))
            .lastTransactionPrice(new BigDecimal("2400.00"))
            .currentValue(new BigDecimal("2400.00"))
            .totalProfitLoss(BigDecimal.ZERO)
            .updatedAt(LocalDateTime.of(2026, 3, 26, 9, 0))
            .build();
    PortfolioEntry freshEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(staleEntry.getPortfolioEntryId())
            .userId(userId)
            .assetSymbol("ETH")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.0"))
            .totalInvested(new BigDecimal("2500.00"))
            .averagePricePerUnit(new BigDecimal("2500.00000000"))
            .lastTransactionPrice(new BigDecimal("2500.00"))
            .currentValue(new BigDecimal("2500.00"))
            .totalProfitLoss(BigDecimal.ZERO)
            .updatedAt(LocalDateTime.of(2026, 3, 26, 10, 0))
            .build();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "ETH",
                    "CRYPTO",
                    "BUY",
                    null,
                    BigDecimal.ONE,
                    new BigDecimal("2500.00"),
                    new BigDecimal("2500.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 3, 26, 10, 0, 0, 0, ZoneOffset.UTC))));
    when(portfolioEntryRepository.findByUserId(userId))
        .thenReturn(List.of(staleEntry))
        .thenReturn(List.of(freshEntry))
        .thenReturn(List.of(freshEntry));
    when(assetPricePort.getCryptoPriceAmount("ETH"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("2500.00")));
    when(portfolioEntryRepository.saveAll(anyList()))
        .thenThrow(
            new ObjectOptimisticLockingFailureException(
                PortfolioEntry.class, staleEntry.getPortfolioEntryId()));

    portfolioService.reconcilePortfolio(userId);
    List<PortfolioEntry> result = portfolioService.getPortfolioEntriesByUser(userId);

    assertThat(result).hasSize(1);
    assertThat(result.getFirst().getTotalInvested()).isEqualByComparingTo("2500.00");
    verify(portfolioEntryRepository).saveAll(anyList());
    verify(portfolioEntryRepository, never()).deleteAllInBatch(anyList());
  }

  @Test
  void shouldReturnPersistedPortfolioEntriesWhenOptimisticLockPersistsAcrossRetries() {
    UUID userId = UUID.randomUUID();
    UUID portfolioEntryId = UUID.randomUUID();
    PortfolioEntry staleEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(portfolioEntryId)
            .userId(userId)
            .assetSymbol("HYPE")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.0"))
            .totalInvested(new BigDecimal("13.40"))
            .averagePricePerUnit(new BigDecimal("13.40000000"))
            .lastTransactionPrice(new BigDecimal("38.34"))
            .currentValue(new BigDecimal("38.34"))
            .totalProfitLoss(new BigDecimal("24.94"))
            .updatedAt(LocalDateTime.of(2026, 4, 8, 18, 0))
            .build();
    PortfolioEntry staleEntrySecondAttempt =
        PortfolioEntry.builder()
            .portfolioEntryId(portfolioEntryId)
            .userId(userId)
            .assetSymbol("HYPE")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.0"))
            .totalInvested(new BigDecimal("13.40"))
            .averagePricePerUnit(new BigDecimal("13.40000000"))
            .lastTransactionPrice(new BigDecimal("38.34"))
            .currentValue(new BigDecimal("38.34"))
            .totalProfitLoss(new BigDecimal("24.94"))
            .updatedAt(LocalDateTime.of(2026, 4, 8, 18, 0))
            .build();
    PortfolioEntry persistedEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(portfolioEntryId)
            .userId(userId)
            .assetSymbol("HYPE")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("0.75"))
            .totalInvested(new BigDecimal("28.00"))
            .averagePricePerUnit(new BigDecimal("37.33333333"))
            .lastTransactionPrice(new BigDecimal("37.33"))
            .currentValue(new BigDecimal("28.00"))
            .totalProfitLoss(BigDecimal.ZERO)
            .updatedAt(LocalDateTime.of(2026, 4, 8, 18, 1))
            .build();

    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "HYPE",
                    "CRYPTO",
                    "BUY",
                    null,
                    BigDecimal.ONE,
                    new BigDecimal("13.40"),
                    new BigDecimal("13.40"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 4, 8, 18, 0, 0, 0, ZoneOffset.UTC))));
    when(portfolioEntryRepository.findByUserId(userId))
        .thenReturn(List.of(staleEntry))
        .thenReturn(List.of(staleEntrySecondAttempt))
        .thenReturn(List.of(persistedEntry))
        .thenReturn(List.of(persistedEntry));
    when(assetPricePort.getCryptoPriceAmount("HYPE"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("38.34")));
    when(portfolioEntryRepository.saveAll(anyList()))
        .thenThrow(
            new ObjectOptimisticLockingFailureException(
                PortfolioEntry.class, staleEntry.getPortfolioEntryId()));

    portfolioService.reconcilePortfolio(userId);
    List<PortfolioEntry> result = portfolioService.getPortfolioEntriesByUser(userId);

    assertThat(result).hasSize(1);
    assertThat(result.getFirst().getAssetSymbol()).isEqualTo("HYPE");
    assertThat(result.getFirst().getTotalQuantity()).isEqualByComparingTo("0.75");
    assertThat(result.getFirst().getCurrentValue()).isEqualByComparingTo("28.00");
    assertThat(result.getFirst().getUpdatedAt()).isEqualTo(LocalDateTime.of(2026, 4, 8, 18, 1));
    verify(portfolioEntryRepository, times(4)).findByUserId(userId);
    verify(portfolioEntryRepository, times(2)).saveAll(anyList());
  }

  @Test
  void shouldReturnCurrentCryptoPrice() {
    when(assetPricePort.getCryptoPriceAmount("ETH"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("2500.00")));

    Optional<BigDecimal> result = portfolioService.getCurrentCryptoPrice("ETH");

    assertThat(result).contains(new BigDecimal("2500.00"));
    verify(assetPricePort).getCryptoPriceAmount("ETH");
  }

  @Test
  void shouldReturnCurrentTimestamp() {
    assertThat(portfolioService.now()).isNotNull();
  }

  @Test
  void shouldCalculateHoldingsPerformanceForHypeUsingAverageCostMethod() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "HYPE",
                    "CRYPTO",
                    "BUY",
                    null,
                    new BigDecimal("100"),
                    new BigDecimal("1000.00"),
                    new BigDecimal("10.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 3, 3, 10, 0, 0, 0, ZoneOffset.UTC)),
                new PortfolioTransactionSnapshot(
                    "HYPE",
                    "CRYPTO",
                    "BUY",
                    null,
                    new BigDecimal("50"),
                    new BigDecimal("500.00"),
                    new BigDecimal("10.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 3, 10, 10, 0, 0, 0, ZoneOffset.UTC)),
                new PortfolioTransactionSnapshot(
                    "HYPE",
                    "CRYPTO",
                    "BUY",
                    null,
                    new BigDecimal("30"),
                    new BigDecimal("691.38"),
                    new BigDecimal("23.046"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 3, 17, 10, 0, 0, 0, ZoneOffset.UTC)),
                new PortfolioTransactionSnapshot(
                    "HYPE",
                    "CRYPTO",
                    "SELL",
                    null,
                    new BigDecimal("40"),
                    new BigDecimal("800.00"),
                    new BigDecimal("20.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 3, 24, 10, 0, 0, 0, ZoneOffset.UTC)),
                new PortfolioTransactionSnapshot(
                    "HYPE",
                    "CRYPTO",
                    "SELL",
                    null,
                    new BigDecimal("50"),
                    new BigDecimal("1750.00"),
                    new BigDecimal("35.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 3, 31, 10, 0, 0, 0, ZoneOffset.UTC))));
    when(assetPricePort.getCryptoPriceAmount("HYPE"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("60.54244444")));
    when(assetCatalogQueryPort.findAssetIdBySymbol("HYPE")).thenReturn(Optional.empty());

    PortfolioHoldingsPerformanceResponse response =
        portfolioService.getHoldingsPerformanceByPortfolioId(userId, "overview", "ALL");

    assertThat(response.series()).isNotEmpty();
    assertThat(response.isProfit()).isTrue();
    assertThat(response.costBasis()).isEqualByComparingTo("2191.38");
    assertThat(response.allTimeProfit()).isEqualByComparingTo("5807.44");
    assertThat(response.allTimeProfitPercent()).isEqualByComparingTo("265.01");
    assertThat(response.firstTransactionDate()).isEqualTo(LocalDate.of(2025, 3, 3));
  }

  @Test
  void holdingsPerformanceConvertsMxnCostToUsdBaseUsingFxRate() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "MELIX",
                    "CRYPTO",
                    "BUY",
                    null,
                    new BigDecimal("1"),
                    new BigDecimal("31562.38"),
                    new BigDecimal("31562.38"),
                    new BigDecimal("78.90"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 9, 17, 10, 0, 0, 0, ZoneOffset.UTC),
                    "MXN")));
    when(fxRateHistoryPort.usdMxnRateOn(any())).thenReturn(Optional.of(new BigDecimal("20")));
    when(assetPricePort.getCryptoPriceAmount("MELIX"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("2000.00")));
    when(assetCatalogQueryPort.findAssetIdBySymbol("MELIX")).thenReturn(Optional.empty());

    PortfolioHoldingsPerformanceResponse response =
        portfolioService.getHoldingsPerformanceByPortfolioId(userId, "overview", "ALL");

    // Costo MXN (31562.38 + 78.90 = 31641.28) normalizado a USD (/20) = 1582.06, NO el crudo en
    // pesos. Antes de ADR-0006 el costo MXN se comparaba contra precio USD -> P&L falso.
    assertThat(response.costBasis()).isEqualByComparingTo("1582.06");
  }

  @Test
  void reconcileKeepsMxnCostInPesosAndValuesAtTodaysRate() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "MELIX",
                    "CRYPTO",
                    "BUY",
                    null,
                    BigDecimal.ONE,
                    new BigDecimal("31562.38"),
                    new BigDecimal("31562.38"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 9, 17, 10, 0, 0, 0, ZoneOffset.UTC),
                    "MXN")));
    when(portfolioEntryRepository.findByUserId(userId)).thenReturn(List.of());
    when(fxRateHistoryPort.usdMxnRateOn(any())).thenReturn(Optional.of(new BigDecimal("17.5147")));
    when(assetPricePort.getCryptoPriceAmount("MELIX"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("1801.22")));

    PortfolioEntry[] saved = new PortfolioEntry[1];
    when(portfolioEntryRepository.saveAll(anyList()))
        .thenAnswer(
            inv -> {
              List<PortfolioEntry> list = inv.getArgument(0);
              saved[0] = list.get(0);
              return list;
            });

    portfolioService.reconcilePortfolio(userId);

    // ADR-0032 D3: la posición en pesos lleva su costo en pesos, sin convertir.
    assertThat(saved[0].getPositionCurrency()).isEqualTo("MXN");
    assertThat(saved[0].getTotalInvested()).isEqualByComparingTo("31562.38");
    // El precio en dólares se convierte a pesos con el tipo de cambio de hoy: 1801.22 × 17.5147.
    assertThat(saved[0].getCurrentValue()).isEqualByComparingTo("31547.83");
    assertThat(saved[0].getTotalProfitLoss()).isEqualByComparingTo("-14.55");
  }

  @Test
  void reconcileAdjustsPreSplitQuantityByStockSplitFactor() {
    UUID userId = UUID.randomUUID();
    // WETO: compra 377.13248 @ $0.11 el 2026-07-31, PRE-split (reverse 100:1 el 2026-08-03).
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "WETO",
                    "STOCK",
                    "BUY",
                    null,
                    new BigDecimal("377.13248"),
                    new BigDecimal("41.46"),
                    new BigDecimal("0.10993"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 7, 31, 14, 30, 0, 0, ZoneOffset.UTC),
                    "USD")));
    when(portfolioEntryRepository.findByUserId(userId)).thenReturn(List.of());
    when(stockSplitPort.splitsFor("WETO"))
        .thenReturn(
            List.of(new StockSplitData("WETO", LocalDate.of(2026, 8, 3), new BigDecimal("0.01"))));

    PortfolioEntry[] saved = new PortfolioEntry[1];
    when(portfolioEntryRepository.saveAll(anyList()))
        .thenAnswer(
            inv -> {
              List<PortfolioEntry> list = inv.getArgument(0);
              saved[0] = list.get(0);
              return list;
            });

    portfolioService.reconcilePortfolio(userId);

    // Compra 07-31 < split 08-03 => cantidad × 0.01: 377.13248 -> 3.7713248. totalInvested intacto.
    assertThat(saved[0].getTotalQuantity()).isEqualByComparingTo("3.7713248");
    assertThat(saved[0].getTotalInvested()).isEqualByComparingTo("41.46");
  }

  @Test
  void reconcileAdjustsOnlyPreSplitBuysWhenSameTickerHasBuysOnBothSides() {
    UUID userId = UUID.randomUUID();
    // Mismo ticker, ambas compras registradas HOY (meses despues del split); solo transaction_date
    // decide: la pre-split se ajusta, la post-split no. WETO reverse 100:1 el 2026-08-03.
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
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
                    "USD"),
                new PortfolioTransactionSnapshot(
                    "WETO",
                    "STOCK",
                    "BUY",
                    null,
                    new BigDecimal("2"),
                    new BigDecimal("100.00"),
                    new BigDecimal("50.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 8, 10, 14, 30, 0, 0, ZoneOffset.UTC),
                    "USD")));
    when(portfolioEntryRepository.findByUserId(userId)).thenReturn(List.of());
    when(stockSplitPort.splitsFor("WETO"))
        .thenReturn(
            List.of(new StockSplitData("WETO", LocalDate.of(2026, 8, 3), new BigDecimal("0.01"))));

    PortfolioEntry[] saved = new PortfolioEntry[1];
    when(portfolioEntryRepository.saveAll(anyList()))
        .thenAnswer(
            inv -> {
              List<PortfolioEntry> list = inv.getArgument(0);
              saved[0] = list.get(0);
              return list;
            });

    portfolioService.reconcilePortfolio(userId);

    // Pre: 100 × 0.01 = 1. Post (08-10 > 08-03): 2 sin ajustar. Total 3 titulos; invertido 150.
    assertThat(saved[0].getTotalQuantity()).isEqualByComparingTo("3");
    assertThat(saved[0].getTotalInvested()).isEqualByComparingTo("150.00");
  }

  @Test
  void reconcileDoesNotAdjustBuyExecutedOnSplitExecutionDate() {
    UUID userId = UUID.randomUUID();
    // Frontera estricta (<, no <=): una compra ejecutada el mismo dia del split ya negocia
    // post-split, asi que NO se ajusta.
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "WETO",
                    "STOCK",
                    "BUY",
                    null,
                    new BigDecimal("5"),
                    new BigDecimal("50.00"),
                    new BigDecimal("10.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2026, 8, 3, 14, 30, 0, 0, ZoneOffset.UTC),
                    "USD")));
    when(portfolioEntryRepository.findByUserId(userId)).thenReturn(List.of());
    when(stockSplitPort.splitsFor("WETO"))
        .thenReturn(
            List.of(new StockSplitData("WETO", LocalDate.of(2026, 8, 3), new BigDecimal("0.01"))));

    PortfolioEntry[] saved = new PortfolioEntry[1];
    when(portfolioEntryRepository.saveAll(anyList()))
        .thenAnswer(
            inv -> {
              List<PortfolioEntry> list = inv.getArgument(0);
              saved[0] = list.get(0);
              return list;
            });

    portfolioService.reconcilePortfolio(userId);

    assertThat(saved[0].getTotalQuantity()).isEqualByComparingTo("5");
    assertThat(saved[0].getTotalInvested()).isEqualByComparingTo("50.00");
  }

  @Test
  void shouldUseCoinGeckoHistoricalSeriesForCryptoHoldingsWhenAssetMappingExists() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "BTC",
                    "CRYPTO",
                    "BUY",
                    null,
                    new BigDecimal("2"),
                    new BigDecimal("20.00"),
                    new BigDecimal("10.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 4, 7, 0, 0, 0, 0, ZoneOffset.UTC))));
    when(assetCatalogQueryPort.findAssetIdBySymbol("BTC")).thenReturn(Optional.of("bitcoin"));
    when(cryptoHistoricalPricePort.getHistoricalUsdPrices(
            org.mockito.ArgumentMatchers.eq("bitcoin"),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any()))
        .thenReturn(
            reactor.core.publisher.Mono.just(
                new CryptoHistoricalPriceSeries(
                    "bitcoin",
                    "usd",
                    List.of(
                        new CryptoHistoricalPricePoint(
                            Instant.parse("2025-04-07T00:00:00Z"), new BigDecimal("10.00")),
                        new CryptoHistoricalPricePoint(
                            Instant.parse("2025-04-08T00:00:00Z"), new BigDecimal("12.00"))))));
    when(assetPricePort.getCryptoPriceAmount("BTC"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("13.00")));

    PortfolioHoldingsPerformanceResponse response =
        portfolioService.getHoldingsPerformanceByPortfolioId(userId, "overview", "ALL");

    assertThat(response.series()).isNotEmpty();
    assertThat(response.series().getFirst().value()).isEqualByComparingTo("20.00");
    assertThat(response.series().get(1).value()).isEqualByComparingTo("24.00");
    assertThat(response.series().getLast().value()).isEqualByComparingTo("26.00");
    verify(cryptoHistoricalPricePort)
        .getHistoricalUsdPrices(
            org.mockito.ArgumentMatchers.eq("bitcoin"),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any());
    verify(cryptoHistoricalPricePort, never())
        .getHistoricalUsdPrices(
            org.mockito.ArgumentMatchers.eq("bitcoin"), org.mockito.ArgumentMatchers.anyInt());
  }

  @Test
  void shouldUseCoinGeckoMarketChartDaysForFixedPeriodsAndKeepAllUsingRange() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "BTC",
                    "CRYPTO",
                    "BUY",
                    null,
                    new BigDecimal("2"),
                    new BigDecimal("20.00"),
                    new BigDecimal("10.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 4, 7, 0, 0, 0, 0, ZoneOffset.UTC))));
    when(assetCatalogQueryPort.findAssetIdBySymbol("BTC")).thenReturn(Optional.of("bitcoin"));
    when(cryptoHistoricalPricePort.getHistoricalUsdPrices("bitcoin", 30))
        .thenReturn(
            reactor.core.publisher.Mono.just(
                new CryptoHistoricalPriceSeries(
                    "bitcoin",
                    "usd",
                    List.of(
                        new CryptoHistoricalPricePoint(
                            Instant.parse("2025-04-07T00:00:00Z"), new BigDecimal("10.00")),
                        new CryptoHistoricalPricePoint(
                            Instant.parse("2025-04-08T00:00:00Z"), new BigDecimal("12.00"))))));
    when(assetPricePort.getCryptoPriceAmount("BTC"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("13.00")));

    PortfolioHoldingsPerformanceResponse response =
        portfolioService.getHoldingsPerformanceByPortfolioId(userId, "overview", "30D");

    assertThat(response.series()).isNotEmpty();
    verify(cryptoHistoricalPricePort).getHistoricalUsdPrices("bitcoin", 30);
    verify(cryptoHistoricalPricePort, never())
        .getHistoricalUsdPrices(
            org.mockito.ArgumentMatchers.eq("bitcoin"),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any());
  }

  @Test
  void totalReturnAddsNetDividendIncomeToCapitalGain() {
    UUID userId = UUID.randomUUID();
    when(transactionHistoryPort.getTransactionsByUser(userId))
        .thenReturn(
            List.of(
                new PortfolioTransactionSnapshot(
                    "BTC",
                    "CRYPTO",
                    "BUY",
                    null,
                    new BigDecimal("2"),
                    new BigDecimal("20.00"),
                    new BigDecimal("10.00"),
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 4, 7, 0, 0, 0, 0, ZoneOffset.UTC)),
                // Dividendo: bruto 4.00, retencion 1.00 -> neto 3.00 (no mueve cantidad ni costo).
                new PortfolioTransactionSnapshot(
                    "BTC",
                    "CRYPTO",
                    "DIVIDEND",
                    null,
                    BigDecimal.ZERO,
                    new BigDecimal("4.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    OffsetDateTime.of(2025, 4, 8, 0, 0, 0, 0, ZoneOffset.UTC),
                    "USD",
                    new BigDecimal("1.00"))));
    when(assetCatalogQueryPort.findAssetIdBySymbol("BTC")).thenReturn(Optional.of("bitcoin"));
    when(cryptoHistoricalPricePort.getHistoricalUsdPrices(
            org.mockito.ArgumentMatchers.eq("bitcoin"),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any()))
        .thenReturn(
            reactor.core.publisher.Mono.just(
                new CryptoHistoricalPriceSeries(
                    "bitcoin",
                    "usd",
                    List.of(
                        new CryptoHistoricalPricePoint(
                            Instant.parse("2025-04-07T00:00:00Z"), new BigDecimal("10.00"))))));
    when(assetPricePort.getCryptoPriceAmount("BTC"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("13.00")));

    PortfolioHoldingsPerformanceResponse response =
        portfolioService.getHoldingsPerformanceByPortfolioId(userId, "overview", "ALL");

    // Plusvalia: 2 BTC a 13 = 26 de valor, costo 20 -> +6. Dividendo neto 3. Total Return 9.
    assertThat(response.allTimeProfit()).isEqualByComparingTo("6.00");
    assertThat(response.dividendIncome()).isEqualByComparingTo("3.00");
    assertThat(response.totalReturn()).isEqualByComparingTo("9.00");
    assertThat(response.totalReturnPercent()).isEqualByComparingTo("45.00"); // 9 / 20
    // Desglose (coord. front): sin ventas -> realizado 0, no-realizado = plusvalia 6.
    assertThat(response.realizedPnl()).isEqualByComparingTo("0.00");
    assertThat(response.unrealizedPnl()).isEqualByComparingTo("6.00");
  }
}
