package com.mx.cryptomonitor.unit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.portfolio.application.port.out.AssetTransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver;
import com.mx.cryptomonitor.portfolio.application.service.PriceUpdateService;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

@ExtendWith(MockitoExtension.class)
class PriceUpdateServiceTest {

  @Mock private MarketDataProvider marketDataProvider;
  @Mock private AssetPricePort assetPricePort;
  @Mock private PortfolioEntryRepository portfolioEntryRepository;
  @Mock private FxRatePort fxRatePort;
  @Mock private AssetTransactionHistoryPort assetTransactionHistoryPort;

  private static final Instant NOW = Instant.parse("2026-11-19T04:10:00Z");
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

  private PriceUpdateService priceUpdateService;

  @BeforeEach
  void wirePriceUpdateService() {
    priceUpdateService =
        new PriceUpdateService(
            new CurrentAssetPriceResolver(assetPricePort, marketDataProvider, fxRatePort, clock),
            assetTransactionHistoryPort,
            portfolioEntryRepository,
            clock);
  }

  @Test
  void updatePricesShouldDoNothingWhenThereAreNoTrackedEntries() {
    when(portfolioEntryRepository.findAll()).thenReturn(java.util.List.of());

    priceUpdateService.updatePrices();

    verify(marketDataProvider, never()).getLatest(any());
    verify(assetPricePort, never()).getCryptoPriceAmount(any());
    verify(portfolioEntryRepository, never()).save(any());
  }

  @Test
  void updatePricesShouldSkipCryptoEntryWhenProviderHasNoPrice() {
    PortfolioEntry btcEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(UUID.randomUUID())
            .assetSymbol("BTC")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.50000000"))
            .totalInvested(new BigDecimal("120000.00"))
            .averagePricePerUnit(new BigDecimal("80000.00000000"))
            .build();
    when(portfolioEntryRepository.findAll()).thenReturn(java.util.List.of(btcEntry));
    when(assetPricePort.getCryptoPriceAmount("BTC"))
        .thenReturn(reactor.core.publisher.Mono.empty());

    priceUpdateService.updatePrices();

    verify(portfolioEntryRepository, never()).save(any());
  }

  @Test
  void updatePricesShouldPersistCurrentValueProfitLossAndTimestampForEachEntry() {
    PortfolioEntry btcEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(UUID.randomUUID())
            .assetSymbol("BTC")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.50000000"))
            .totalInvested(new BigDecimal("120000.00"))
            .averagePricePerUnit(new BigDecimal("80000.00000000"))
            .lastUpdated(LocalDateTime.now().minusDays(1))
            .build();

    when(portfolioEntryRepository.findAll()).thenReturn(java.util.List.of(btcEntry));
    when(assetPricePort.getCryptoPriceAmount("BTC"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("95000.00")));
    when(portfolioEntryRepository.save(any(PortfolioEntry.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    priceUpdateService.updatePrices();

    ArgumentCaptor<PortfolioEntry> captor = ArgumentCaptor.forClass(PortfolioEntry.class);
    verify(portfolioEntryRepository).save(captor.capture());
    PortfolioEntry saved = captor.getValue();

    assertThat(saved.getCurrentValue()).isEqualByComparingTo("142500.00000000");
    assertThat(saved.getTotalProfitLoss()).isEqualByComparingTo("22500.00000000");
    assertThat(saved.getLastUpdated()).isNotNull();
  }

  @Test
  void updatePricesShouldContinueWithRemainingEntriesWhenOneProviderCallFails() {
    PortfolioEntry btcEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(UUID.randomUUID())
            .assetSymbol("BTC")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("1.50000000"))
            .totalInvested(new BigDecimal("120000.00"))
            .averagePricePerUnit(new BigDecimal("80000.00000000"))
            .build();
    PortfolioEntry ethEntry =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(UUID.randomUUID())
            .assetSymbol("ETH")
            .assetType("CRYPTO")
            .totalQuantity(new BigDecimal("10.00000000"))
            .totalInvested(new BigDecimal("20000.00"))
            .averagePricePerUnit(new BigDecimal("2000.00000000"))
            .build();

    when(portfolioEntryRepository.findAll()).thenReturn(java.util.List.of(btcEntry, ethEntry));
    when(assetPricePort.getCryptoPriceAmount("BTC"))
        .thenReturn(
            reactor.core.publisher.Mono.error(
                new org.springframework.web.reactive.function.client.WebClientRequestException(
                    new java.net.UnknownHostException("pro-api.coinmarketcap.com"),
                    org.springframework.http.HttpMethod.GET,
                    java.net.URI.create("https://pro-api.coinmarketcap.com"),
                    new org.springframework.http.HttpHeaders())));
    when(assetPricePort.getCryptoPriceAmount("ETH"))
        .thenReturn(reactor.core.publisher.Mono.just(new BigDecimal("2500.00")));
    when(portfolioEntryRepository.save(any(PortfolioEntry.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    priceUpdateService.updatePrices();

    ArgumentCaptor<PortfolioEntry> captor = ArgumentCaptor.forClass(PortfolioEntry.class);
    verify(portfolioEntryRepository).save(captor.capture());
    assertThat(captor.getValue().getAssetSymbol()).isEqualTo("ETH");
  }

  @Test
  void governmentBondIsValuedByAccrualWithoutCallingTheStockChain() {
    UUID userId = UUID.randomUUID();
    PortfolioEntry cetes = bond(userId, "CETES91", LocalDateTime.of(2026, 11, 18, 12, 0));
    when(portfolioEntryRepository.findAll()).thenReturn(List.of(cetes));
    // 100 titulos comprados el 2026-08-21 a 9.80 con nominal 10.00 y vencimiento a 100 dias.
    when(assetTransactionHistoryPort.getTransactionsByUserAndSymbol(userId, "CETES91"))
        .thenReturn(
            List.of(
                bondBuy(
                    "CETES91",
                    OffsetDateTime.of(2026, 8, 21, 0, 0, 0, 0, ZoneOffset.UTC),
                    LocalDate.of(2026, 11, 29),
                    "980.00",
                    "1000.00")));
    when(portfolioEntryRepository.save(any(PortfolioEntry.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    priceUpdateService.updatePrices();

    verify(marketDataProvider, never()).getLatest(any());
    ArgumentCaptor<PortfolioEntry> captor = ArgumentCaptor.forClass(PortfolioEntry.class);
    verify(portfolioEntryRepository).save(captor.capture());
    // 90 de 100 dias devengados: 9.80 + 0.20 * 0.9 = 9.98 por titulo.
    assertThat(captor.getValue().getCurrentValue()).isEqualByComparingTo("998.00");
    assertThat(captor.getValue().getLastUpdated()).isEqualTo(LocalDateTime.of(2026, 11, 19, 4, 10));
  }

  @Test
  void governmentBondAlreadyValuedTodayIsSkipped() {
    PortfolioEntry cetes = bond(UUID.randomUUID(), "CETES91", LocalDateTime.of(2026, 11, 19, 0, 5));
    when(portfolioEntryRepository.findAll()).thenReturn(List.of(cetes));

    priceUpdateService.updatePrices();

    verify(assetTransactionHistoryPort, never()).getTransactionsByUserAndSymbol(any(), any());
    verify(portfolioEntryRepository, never()).save(any());
  }

  @Test
  void governmentBondWithoutFaceValueKeepsPreviousValueAndSkipsTheStockChain() {
    UUID userId = UUID.randomUUID();
    PortfolioEntry bond = bond(userId, "LF270617", null);
    when(portfolioEntryRepository.findAll()).thenReturn(List.of(bond));
    when(assetTransactionHistoryPort.getTransactionsByUserAndSymbol(userId, "LF270617"))
        .thenReturn(List.of());

    priceUpdateService.updatePrices();

    verify(marketDataProvider, never()).getLatest(any());
    verify(portfolioEntryRepository, never()).save(any());
  }

  @Test
  void usdMxnIsValuedWithTheBanxicoRate() {
    PortfolioEntry usd =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(UUID.randomUUID())
            .assetSymbol("USDMXN")
            .assetType("FOREX")
            // Dólares comprados con pesos: el valor es pesos por dólar × cantidad.
            .positionCurrency("MXN")
            .totalQuantity(new BigDecimal("1000"))
            .totalInvested(new BigDecimal("18000.00"))
            .build();
    when(portfolioEntryRepository.findAll()).thenReturn(List.of(usd));
    when(fxRatePort.usdMxnRate()).thenReturn(Optional.of(new BigDecimal("18.6723")));
    when(portfolioEntryRepository.save(any(PortfolioEntry.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    priceUpdateService.updatePrices();

    verify(marketDataProvider, never()).getLatest(any());
    ArgumentCaptor<PortfolioEntry> captor = ArgumentCaptor.forClass(PortfolioEntry.class);
    verify(portfolioEntryRepository).save(captor.capture());
    assertThat(captor.getValue().getCurrentValue()).isEqualByComparingTo("18672.30");
  }

  @Test
  void stockKeepsUsingTheQuoteChain() {
    PortfolioEntry googl =
        PortfolioEntry.builder()
            .portfolioEntryId(UUID.randomUUID())
            .userId(UUID.randomUUID())
            .assetSymbol("GOOGL")
            .assetType("STOCK")
            .totalQuantity(new BigDecimal("2"))
            .totalInvested(new BigDecimal("300.00"))
            .build();
    when(portfolioEntryRepository.findAll()).thenReturn(List.of(googl));
    when(marketDataProvider.getLatest("GOOGL")).thenReturn(Optional.of(new BigDecimal("175.50")));
    when(portfolioEntryRepository.save(any(PortfolioEntry.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    priceUpdateService.updatePrices();

    ArgumentCaptor<PortfolioEntry> captor = ArgumentCaptor.forClass(PortfolioEntry.class);
    verify(portfolioEntryRepository).save(captor.capture());
    assertThat(captor.getValue().getCurrentValue()).isEqualByComparingTo("351.00");
  }

  private static PortfolioEntry bond(UUID userId, String symbol, LocalDateTime lastUpdated) {
    return PortfolioEntry.builder()
        .portfolioEntryId(UUID.randomUUID())
        .userId(userId)
        .assetSymbol(symbol)
        .assetType("GOVERNMENT_BOND")
        // CETES comprados en pesos: la posición y su devengo están en pesos (ADR-0032).
        .positionCurrency("MXN")
        .totalQuantity(new BigDecimal("100"))
        .totalInvested(new BigDecimal("980.00"))
        .lastUpdated(lastUpdated)
        .build();
  }

  private static PortfolioTransactionSnapshot bondBuy(
      String symbol, OffsetDateTime date, LocalDate maturity, String total, String face) {
    return new PortfolioTransactionSnapshot(
        symbol,
        "GOVERNMENT_BOND",
        "BUY",
        null,
        new BigDecimal("100"),
        new BigDecimal(total),
        null,
        BigDecimal.ZERO,
        null,
        date,
        "MXN",
        null,
        maturity,
        new BigDecimal(face),
        null);
  }
}
