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
import com.mx.cryptomonitor.marketdata.application.service.DelistingDetector;
import com.mx.cryptomonitor.marketdata.application.service.StockQuoteOrchestrator;
import com.mx.cryptomonitor.marketdata.domain.exception.AlphaVantageInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** El orquestador deja de cotizar un símbolo dado de baja y avisa al detector (ADR-0040 F1). */
@ExtendWith(MockitoExtension.class)
class StockQuoteOrchestratorDelistingTest {

  private static final Instant NOW = Instant.parse("2026-11-20T19:00:00Z");

  @Mock private StockQuoteProvider provider;
  @Mock private LastKnownQuotePort quoteStore;
  @Mock private ClosedMarketQuotePolicy policy;
  @Mock private OfficialClosePort officialClose;
  @Mock private UnknownSymbolPort unknownSymbols;
  @Mock private DelistingDetector delistings;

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
            delistings,
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC));
    lenient().when(provider.providerName()).thenReturn("twelvedata");
    lenient().when(quoteStore.findHeld(any())).thenReturn(Optional.empty());
    lenient().when(quoteStore.findLast(any())).thenReturn(Optional.empty());
    lenient().when(policy.closedWindow(Market.US_EQUITY)).thenReturn(Optional.empty());
  }

  @Test
  void delistedSymbolAnswersWithoutPriceAndWithoutTouchingProvidersOrMemories() {
    when(delistings.isDelisted("SYNT")).thenReturn(true);

    assertThat(orchestrator.getLatest(" synt ")).isEmpty();

    verifyNoInteractions(provider, quoteStore, unknownSymbols, officialClose, policy);
    verify(delistings, never()).suspect(any());
    assertThat(served("delisted")).isEqualTo(1.0);
  }

  @Test
  void invalidSymbolFromAProviderAsksTheDetectorToVerify() {
    when(provider.getLatest("SYNT"))
        .thenThrow(new AlphaVantageInvalidSymbolException("Invalid API call"));

    assertThatThrownBy(() -> orchestrator.getLatest("SYNT"))
        .isInstanceOf(ExternalProviderInvalidSymbolException.class);

    verify(delistings).suspect("SYNT");
  }

  @Test
  void chainWithoutAnyPriceAsksTheDetectorToVerify() {
    when(provider.getLatest("SYNT")).thenReturn(Optional.empty());

    assertThat(orchestrator.getLatest("SYNT")).isEmpty();

    verify(delistings).suspect("SYNT");
  }

  @Test
  void quotedSymbolIsNeverSuspected() {
    when(provider.getLatest("AAPL")).thenReturn(Optional.of(new BigDecimal("230.15")));

    assertThat(orchestrator.getLatest("AAPL")).contains(new BigDecimal("230.15"));

    verify(delistings, never()).suspect(any());
  }

  @Test
  void withoutDetectorTheChainBehavesAsBefore() {
    StockQuoteOrchestrator plain =
        new StockQuoteOrchestrator(
            List.of(provider),
            quoteStore,
            policy,
            officialClose,
            unknownSymbols,
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC));
    when(provider.getLatest("SYNT")).thenReturn(Optional.empty());

    assertThat(plain.getLatest("SYNT")).isEmpty();

    verifyNoInteractions(delistings);
  }

  private double served(String source) {
    return meterRegistry.get("marketdata.quote.served").tag("source", source).counter().count();
  }
}
