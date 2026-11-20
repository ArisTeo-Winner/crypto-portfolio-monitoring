package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.OfficialClosePort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockQuoteProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.UnknownSymbolPort;
import com.mx.cryptomonitor.marketdata.application.service.ClosedMarketQuotePolicy;
import com.mx.cryptomonitor.marketdata.application.service.StockQuoteOrchestrator;
import com.mx.cryptomonitor.marketdata.domain.exception.AlphaVantageInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderUpstreamException;
import com.mx.cryptomonitor.marketdata.domain.model.ClosedWindow;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.StockQuote;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Memoria de símbolos que un proveedor declaró inexistentes (ADR-0035). */
@ExtendWith(MockitoExtension.class)
class StockQuoteOrchestratorUnknownSymbolTest {

  private static final Instant NOW = Instant.parse("2026-11-19T04:10:00Z");

  @Mock private StockQuoteProvider provider;
  @Mock private LastKnownQuotePort quoteStore;
  @Mock private ClosedMarketQuotePolicy policy;
  @Mock private OfficialClosePort officialClose;
  @Mock private UnknownSymbolPort unknownSymbols;

  private SimpleMeterRegistry meterRegistry;
  private StockQuoteOrchestrator orchestrator;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    orchestrator =
        new StockQuoteOrchestrator(
            List.of(provider),
            quoteStore,
            policy,
            officialClose,
            unknownSymbols,
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC));
    lenient().when(provider.providerName()).thenReturn("twelvedata");
    lenient().when(quoteStore.findHeld(any())).thenReturn(Optional.empty());
    lenient().when(quoteStore.findLast(any())).thenReturn(Optional.empty());
    lenient().when(policy.closedWindow(Market.US_EQUITY)).thenReturn(Optional.empty());
  }

  @Test
  void markedSymbolIsRejectedWithoutTouchingAnyProviderOrTheEndOfDayCheck() {
    when(unknownSymbols.isUnknown("CETES91")).thenReturn(true);

    assertThatThrownBy(() -> orchestrator.getLatest("cetes91"))
        .isInstanceOf(ExternalProviderInvalidSymbolException.class);

    verifyNoInteractions(provider, officialClose, policy);
    verify(unknownSymbols, never()).markUnknown(any(), any());
    assertThat(
            meterRegistry
                .get("marketdata.quote.served")
                .tag("source", "unknown_symbol_cached")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void explicitInvalidSymbolMarksTheSymbol() {
    when(policy.closedWindow(Market.US_EQUITY))
        .thenReturn(
            Optional.of(
                new ClosedWindow(
                    LocalDate.of(2026, 11, 18), Instant.parse("2026-11-19T14:30:00Z"), false)));
    when(officialClose.find("CETES91")).thenReturn(Optional.empty());
    when(provider.getLatest("CETES91"))
        .thenThrow(new AlphaVantageInvalidSymbolException("Invalid API call"));

    assertThatThrownBy(() -> orchestrator.getLatest("CETES91"))
        .isInstanceOf(ExternalProviderInvalidSymbolException.class);

    verify(unknownSymbols).markUnknown("CETES91", "alphavantage");
    assertThat(meterRegistry.get("marketdata.quote.unknown-symbol.recorded").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void theSameCanonicalSymbolIsCheckedMarkedAndSentToProviders() {
    when(provider.getLatest("NEWCO"))
        .thenThrow(new AlphaVantageInvalidSymbolException("Invalid API call"));

    assertThatThrownBy(() -> orchestrator.getLatest(" newco "))
        .isInstanceOf(ExternalProviderInvalidSymbolException.class);

    verify(unknownSymbols).isUnknown("NEWCO");
    verify(provider).getLatest("NEWCO");
    verify(unknownSymbols).markUnknown("NEWCO", "alphavantage");
  }

  @Test
  void textThatIsNotTickerShapedNeverTouchesTheMemory() {
    when(provider.getLatest("DROP TABLE;"))
        .thenThrow(new AlphaVantageInvalidSymbolException("Invalid API call"));

    assertThatThrownBy(() -> orchestrator.getLatest("drop table;"))
        .isInstanceOf(ExternalProviderInvalidSymbolException.class);

    verifyNoInteractions(unknownSymbols);
  }

  @Test
  void tickerShapesWithDotsDashesCaretsAndEqualsUseTheMemory() {
    for (String ticker : List.of("BRK.B", "BF-B", "^GSPC", "AMXL.MX", "GC=F")) {
      when(provider.getLatest(ticker)).thenReturn(Optional.of(BigDecimal.ONE));
      orchestrator.getLatest(ticker);
      verify(unknownSymbols).isUnknown(ticker);
    }
  }

  @Test
  void symbolWithARecentPriceIsNotMarked() {
    when(quoteStore.findLast("GOOGL"))
        .thenReturn(Optional.of(new StockQuote(new BigDecimal("175.50"), NOW, "eodhd", null)));
    when(provider.getLatest("GOOGL"))
        .thenThrow(new AlphaVantageInvalidSymbolException("Invalid API call"));

    assertThatThrownBy(() -> orchestrator.getLatest("GOOGL"))
        .isInstanceOf(ExternalProviderInvalidSymbolException.class);

    verify(unknownSymbols, never()).markUnknown(any(), any());
    assertThat(meterRegistry.get("marketdata.quote.unknown-symbol.suspicious").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void rateLimitDoesNotMarkTheSymbol() {
    when(provider.getLatest("USDMXN"))
        .thenThrow(new ExternalProviderRateLimitException("twelvedata", "429"));

    assertThatThrownBy(() -> orchestrator.getLatest("USDMXN"))
        .isInstanceOf(ExternalProviderRateLimitException.class);

    verify(unknownSymbols, never()).markUnknown(any(), any());
  }

  @Test
  void temporaryErrorDoesNotMarkTheSymbol() {
    when(provider.getLatest("ABC261231"))
        .thenThrow(new ExternalProviderUpstreamException("eodhd", "EODHD respondio HTTP 500"));

    assertThatThrownBy(() -> orchestrator.getLatest("ABC261231"))
        .isInstanceOf(ExternalProviderUpstreamException.class);

    verify(unknownSymbols, never()).markUnknown(any(), any());
  }

  @Test
  void emptyAnswerDoesNotMarkTheSymbol() {
    when(provider.getLatest("NEWIPO")).thenReturn(Optional.empty());

    assertThat(orchestrator.getLatest("NEWIPO")).isEmpty();

    verify(unknownSymbols, never()).markUnknown(any(), any());
  }

  @Test
  void withoutTheMemoryTheChainBehavesAsBefore() {
    StockQuoteOrchestrator legacy =
        new StockQuoteOrchestrator(
            List.of(provider),
            quoteStore,
            policy,
            officialClose,
            new SimpleMeterRegistry(),
            Clock.fixed(NOW, ZoneOffset.UTC));
    when(provider.getLatest("CETES91"))
        .thenThrow(new AlphaVantageInvalidSymbolException("Invalid API call"));

    assertThatThrownBy(() -> legacy.getLatest("CETES91"))
        .isInstanceOf(ExternalProviderInvalidSymbolException.class);

    verifyNoInteractions(unknownSymbols);
  }
}
