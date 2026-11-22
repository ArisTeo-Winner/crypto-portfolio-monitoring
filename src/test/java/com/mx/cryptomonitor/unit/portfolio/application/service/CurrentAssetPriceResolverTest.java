package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver;

import reactor.core.publisher.Mono;

/** Fuente del precio actual según el tipo de activo (ADR-0035). */
@ExtendWith(MockitoExtension.class)
class CurrentAssetPriceResolverTest {

  private static final Supplier<List<PortfolioTransactionSnapshot>> NO_TRANSACTIONS = List::of;

  @Mock private AssetPricePort assetPricePort;
  @Mock private MarketDataProvider marketDataProvider;
  @Mock private FxRatePort fxRatePort;

  private CurrentAssetPriceResolver resolver;

  @BeforeEach
  void setUp() {
    resolver =
        new CurrentAssetPriceResolver(
            assetPricePort,
            marketDataProvider,
            fxRatePort,
            Clock.fixed(Instant.parse("2026-11-19T04:10:00Z"), ZoneOffset.UTC));
  }

  @Test
  void cryptoUsesTheCryptoPricePort() {
    when(assetPricePort.getCryptoPriceAmount("BTC")).thenReturn(Mono.just(new BigDecimal("95000")));

    assertThat(resolver.currentPrice("BTC", "CRYPTO", NO_TRANSACTIONS))
        .contains(new BigDecimal("95000"));
    verifyNoInteractions(marketDataProvider, fxRatePort);
  }

  @Test
  void stocksEtfsAndIndicesUseTheQuoteChain() {
    when(marketDataProvider.getLatest(any())).thenReturn(Optional.of(BigDecimal.TEN));

    assertThat(resolver.currentPrice("GOOGL", "STOCK", NO_TRANSACTIONS)).contains(BigDecimal.TEN);
    assertThat(resolver.currentPrice("VOO", "ETF", NO_TRANSACTIONS)).contains(BigDecimal.TEN);
    assertThat(resolver.currentPrice("SPX", "INDEX", NO_TRANSACTIONS)).contains(BigDecimal.TEN);
  }

  @Test
  void londonListingIsNotPricedWithTheUsTickerUntilGbpFxExists() {
    ListingQuotePort listingQuotes = org.mockito.Mockito.mock(ListingQuotePort.class);
    when(listingQuotes.routes("XLON")).thenReturn(true);
    CurrentAssetPriceResolver routed =
        new CurrentAssetPriceResolver(
            assetPricePort,
            marketDataProvider,
            fxRatePort,
            listingQuotes,
            Clock.fixed(Instant.parse("2026-11-19T04:10:00Z"), ZoneOffset.UTC));

    assertThat(routed.currentPrice("SYNT", "STOCK", "XLON", NO_TRANSACTIONS)).isEmpty();

    verifyNoInteractions(marketDataProvider);
  }

  @Test
  void usAndSicListingsKeepUsingTheUsChain() {
    ListingQuotePort listingQuotes = org.mockito.Mockito.mock(ListingQuotePort.class);
    when(listingQuotes.routes(any())).thenReturn(false);
    when(marketDataProvider.getLatest("MELI")).thenReturn(Optional.of(BigDecimal.TEN));
    CurrentAssetPriceResolver routed =
        new CurrentAssetPriceResolver(
            assetPricePort,
            marketDataProvider,
            fxRatePort,
            listingQuotes,
            Clock.fixed(Instant.parse("2026-11-19T04:10:00Z"), ZoneOffset.UTC));

    assertThat(routed.currentPrice("MELI", "STOCK", "XMEX", NO_TRANSACTIONS))
        .contains(BigDecimal.TEN);
    assertThat(routed.currentPrice("MELI", "STOCK", "XNAS", NO_TRANSACTIONS))
        .contains(BigDecimal.TEN);
  }

  @Test
  void governmentBondUsesTheSameAccrualAsTheCharts() {
    PortfolioTransactionSnapshot buy =
        new PortfolioTransactionSnapshot(
            "CETES91",
            "GOVERNMENT_BOND",
            "BUY",
            null,
            new BigDecimal("100"),
            new BigDecimal("980.00"),
            null,
            BigDecimal.ZERO,
            null,
            OffsetDateTime.of(2026, 8, 21, 0, 0, 0, 0, ZoneOffset.UTC),
            "MXN",
            null,
            LocalDate.of(2026, 11, 29),
            new BigDecimal("1000.00"),
            null);

    Optional<BigDecimal> price =
        resolver.currentPrice("CETES91", "GOVERNMENT_BOND", () -> List.of(buy));

    assertThat(price).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("9.98"));
    verifyNoInteractions(marketDataProvider);
  }

  @Test
  void legacyBondAliasIsTreatedAsGovernmentBond() {
    assertThat(resolver.currentPrice("CETES91", "BONOS", NO_TRANSACTIONS)).isEmpty();
    verifyNoInteractions(marketDataProvider);
  }

  @Test
  void usdMxnUsesTheBanxicoRateWhateverTheSeparator() {
    when(fxRatePort.usdMxnRate()).thenReturn(Optional.of(new BigDecimal("18.6723")));

    assertThat(resolver.currentPrice("USDMXN", "FOREX", NO_TRANSACTIONS))
        .contains(new BigDecimal("18.6723"));
    assertThat(resolver.currentPrice("usd/mxn", "FOREX", NO_TRANSACTIONS))
        .contains(new BigDecimal("18.6723"));
    verifyNoInteractions(marketDataProvider);
  }

  @Test
  void otherForexPairsAndCorporateBondsHaveNoSource() {
    assertThat(resolver.currentPrice("EURMXN", "FOREX", NO_TRANSACTIONS)).isEmpty();
    assertThat(resolver.currentPrice("ACME30", "CORPORATE_BOND", NO_TRANSACTIONS)).isEmpty();
    verify(fxRatePort, never()).usdMxnRate();
    verifyNoInteractions(marketDataProvider);
  }

  @Test
  void unknownTypeKeepsThePreviousBehaviour() {
    when(marketDataProvider.getLatest("XYZ")).thenReturn(Optional.empty());

    assertThat(resolver.currentPrice("XYZ", "COMMODITY", NO_TRANSACTIONS)).isEmpty();
    verify(marketDataProvider).getLatest("XYZ");
  }

  @Test
  void transactionsAreOnlyReadForBonds() {
    when(marketDataProvider.getLatest("GOOGL")).thenReturn(Optional.of(BigDecimal.ONE));

    resolver.currentPrice(
        "GOOGL",
        "STOCK",
        () -> {
          throw new AssertionError("no deberia leer operaciones de una accion");
        });
  }
}
