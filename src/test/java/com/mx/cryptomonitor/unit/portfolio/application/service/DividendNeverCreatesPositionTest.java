package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoHistoricalPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioTransactionCommand;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioService;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

/**
 * ADR-0053 D4 (F0): NVDA comprada en el SIC en pesos recibe dividendos declarados en dólares. El
 * dividendo se asocia a la posición en pesos y no crea una posición vacía en dólares.
 */
class DividendNeverCreatesPositionTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID PORTFOLIO = UUID.randomUUID();

  private final PortfolioEntryRepository repository = mock(PortfolioEntryRepository.class);
  private final PortfolioService service =
      new PortfolioService(
          repository,
          mock(CurrentAssetPriceResolver.class),
          mock(AssetPricePort.class),
          mock(CryptoHistoricalPricePort.class),
          mock(AssetCatalogQueryPort.class),
          mock(TransactionHistoryPort.class),
          mock(FxRateHistoryPort.class),
          mock(StockSplitPort.class));

  @Test
  void usdDividendAttachesToThePesoPositionWithoutTouchingIt() {
    PortfolioEntry nvdaMxn = entry("MXN", "2", "6633.18");
    when(repository.findByPortfolioIdAndAssetSymbol(PORTFOLIO, "NVDA"))
        .thenReturn(List.of(nvdaMxn));

    UUID linked = service.applyTransaction(USER, dividend("USD", PORTFOLIO));

    assertThat(linked).isEqualTo(nvdaMxn.getPortfolioEntryId());
    assertThat(nvdaMxn.getTotalQuantity()).isEqualByComparingTo("2");
    assertThat(nvdaMxn.getTotalInvested()).isEqualByComparingTo("6633.18");
    verify(repository, never()).save(any());
  }

  @Test
  void prefersThePositionWithSharesOverAnEmptyRowInTheDividendCurrency() {
    PortfolioEntry phantomUsd = entry("USD", "0", "0");
    PortfolioEntry nvdaMxn = entry("MXN", "2", "6633.18");
    when(repository.findByPortfolioIdAndAssetSymbol(PORTFOLIO, "NVDA"))
        .thenReturn(List.of(phantomUsd, nvdaMxn));

    UUID linked = service.applyTransaction(USER, dividend("USD", PORTFOLIO));

    assertThat(linked).isEqualTo(nvdaMxn.getPortfolioEntryId());
    verify(repository, never()).save(any());
  }

  @Test
  void withTwoHoldingsPrefersTheOneInTheDividendCurrency() {
    PortfolioEntry nvdaUsd = entry("USD", "1", "180");
    PortfolioEntry nvdaMxn = entry("MXN", "2", "6633.18");
    when(repository.findByPortfolioIdAndAssetSymbol(PORTFOLIO, "NVDA"))
        .thenReturn(List.of(nvdaMxn, nvdaUsd));

    UUID linked = service.applyTransaction(USER, dividend("USD", PORTFOLIO));

    assertThat(linked).isEqualTo(nvdaUsd.getPortfolioEntryId());
  }

  @Test
  void withoutPortfolioUsesTheUsersHolding() {
    PortfolioEntry nvdaMxn = entry("MXN", "2", "6633.18");
    when(repository.findByUserIdAndAssetSymbol(USER, "NVDA")).thenReturn(List.of(nvdaMxn));

    UUID linked = service.applyTransaction(USER, dividend("USD", null));

    assertThat(linked).isEqualTo(nvdaMxn.getPortfolioEntryId());
    verify(repository, never()).save(any());
  }

  private static PortfolioTransactionCommand dividend(String currency, UUID portfolioId) {
    return new PortfolioTransactionCommand(
        "NVDA",
        "STOCK",
        "DIVIDEND",
        null,
        BigDecimal.ZERO,
        new BigDecimal("0.50"),
        null,
        currency,
        portfolioId);
  }

  private static PortfolioEntry entry(String currency, String quantity, String invested) {
    return PortfolioEntry.builder()
        .portfolioEntryId(UUID.randomUUID())
        .userId(USER)
        .portfolioId(PORTFOLIO)
        .assetSymbol("NVDA")
        .assetType("STOCK")
        .positionCurrency(currency)
        .totalQuantity(new BigDecimal(quantity))
        .totalInvested(new BigDecimal(invested))
        .build();
  }
}
