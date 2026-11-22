package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.LocalTickerPort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.marketdata.application.service.ListingQuoteService;
import com.mx.cryptomonitor.marketdata.domain.exception.AlphaVantageInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.model.StockQuote;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Ruteo de precio por bolsa (ADR-0040 F3). Precio real de Synthomer el 2026-11-20: 102.6 GBX. */
@ExtendWith(MockitoExtension.class)
class ListingQuoteServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-20T21:00:00Z");
  private static final BigDecimal SYNTHOMER_GBP = new BigDecimal("1.026");

  @Mock private ListingQuoteProvider eodhd;
  @Mock private ListingQuoteProvider alphaVantage;
  @Mock private MarketDataProvider usChain;
  @Mock private LastKnownQuotePort quoteStore;

  private SimpleMeterRegistry meterRegistry;
  private ListingQuoteService service;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    service =
        new ListingQuoteService(
            List.of(eodhd, alphaVantage),
            usChain,
            quoteStore,
            Set.of("xlon"),
            Duration.ofHours(4),
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC));
    lenient().when(eodhd.providerName()).thenReturn("eodhd");
    lenient().when(alphaVantage.providerName()).thenReturn("alphavantage");
    lenient().when(eodhd.supports("XLON")).thenReturn(true);
    lenient().when(alphaVantage.supports("XLON")).thenReturn(true);
  }

  @Test
  void usListingsAndListingsWithoutExchangeUseTheUsChainUnchanged() {
    when(usChain.getLatest("MELI")).thenReturn(Optional.of(new BigDecimal("1650.10")));

    assertThat(service.latest(new ListingRef("meli", "XNAS", "USD")))
        .map(ListingQuote::price)
        .contains(new BigDecimal("1650.10"));
    assertThat(service.latest(new ListingRef("MELI", "arcx", null)))
        .map(ListingQuote::currency)
        .contains("USD");
    assertThat(service.latest(new ListingRef("MELI", null, null))).isPresent();
    verifyNoInteractions(eodhd, alphaVantage, quoteStore);
    assertThat(service.routes("XLON")).isTrue();
    assertThat(service.routes("XMEX")).isFalse();
  }

  @Test
  void aNonUsExchangeWithoutProviderHasNoQuoteInsteadOfTheUsPriceLabelledUsd() {
    // BIMBOA de la BMV no es un ticker de EUA: antes salía el precio de la cadena de EUA con
    // etiqueta USD (o el de otro valor con el mismo ticker).
    assertThat(service.latest(new ListingRef("BIMBOA", "XMEX", "MXN"))).isEmpty();
    assertThat(service.latest(new ListingRef("MELI", "xmex", null))).isEmpty();
    assertThat(service.latest(new ListingRef("SYNT", "ZZZZ", null))).isEmpty();
    verifyNoInteractions(usChain, eodhd, alphaVantage, quoteStore);
  }

  @Test
  void theMexicanExchangeHasAQuoteInPesosWithoutChangingValuation() {
    ListingQuoteProvider databursatil = mock(ListingQuoteProvider.class);
    when(databursatil.supports("XMEX")).thenReturn(true);
    ListingQuoteService withBmv =
        new ListingQuoteService(
            List.of(databursatil, eodhd),
            usChain,
            quoteStore,
            Set.of("XLON"),
            Set.of("xmex"),
            Duration.ofHours(4),
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC));
    ListingRef bimbo = new ListingRef("BIMBOA", "XMEX", "MXN");
    when(quoteStore.findLast("XMEX:BIMBOA")).thenReturn(Optional.empty());
    when(databursatil.latest(bimbo))
        .thenReturn(
            Optional.of(new ListingQuote(new BigDecimal("71.78"), "MXN", NOW, "databursatil")));

    // Sin moneda en la petición, la de la BMV.
    Optional<ListingQuote> quote = withBmv.latest(new ListingRef("bimboa", "XMEX", null));

    assertThat(quote).map(ListingQuote::currency).contains("MXN");
    assertThat(quote).map(ListingQuote::price).contains(new BigDecimal("71.78"));
    verify(quoteStore).saveLast(eq("XMEX:BIMBOA"), any());
    verifyNoInteractions(usChain);
    // La valuación pregunta routes(): las compras en pesos (SIC incluido) siguen con el precio de
    // EUA hasta resolver la moneda funcional (ADR-0032).
    assertThat(withBmv.routes("XMEX")).isFalse();
    assertThat(withBmv.routes("XLON")).isTrue();
  }

  @Test
  void aSicStockAskedWithItsUsTickerIsQuotedWithItsBmvTicker() {
    ListingQuoteProvider databursatil = mock(ListingQuoteProvider.class);
    when(databursatil.supports("XMEX")).thenReturn(true);
    // Identidad de listados (ADR-0040): MELI del SIC es MELIN en la BMV (comprobante "MELI N").
    LocalTickerPort localTickers =
        (ticker, code) ->
            "MELI".equals(ticker) && "MM".equals(code) ? Optional.of("melin") : Optional.empty();
    ListingQuoteService withBmv =
        new ListingQuoteService(
            List.of(databursatil),
            usChain,
            quoteStore,
            Set.of("XLON"),
            Set.of("XMEX"),
            Duration.ofHours(4),
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC),
            localTickers);
    ListingRef melin = new ListingRef("MELIN", "XMEX", "MXN");
    when(quoteStore.findLast("XMEX:MELIN")).thenReturn(Optional.empty());
    when(databursatil.latest(melin))
        .thenReturn(
            Optional.of(new ListingQuote(new BigDecimal("31562.38"), "MXN", NOW, "databursatil")));

    Optional<ListingQuote> quote = withBmv.latest(new ListingRef("meli", "XMEX", null));

    assertThat(quote).map(ListingQuote::price).contains(new BigDecimal("31562.38"));
    assertThat(quote).map(ListingQuote::currency).contains("MXN");
    // Mismo registro que pedirlo como MELIN: los dos tickers comparten precio y caché.
    verify(quoteStore).saveLast(eq("XMEX:MELIN"), any());

    // Sin ticker local conocido se pide tal cual; y en EUA nunca se traduce.
    when(quoteStore.findLast("XMEX:BIMBOA")).thenReturn(Optional.empty());
    withBmv.latest(new ListingRef("BIMBOA", "XMEX", null));
    verify(databursatil).latest(new ListingRef("BIMBOA", "XMEX", "MXN"));
    when(usChain.getLatest("MELI")).thenReturn(Optional.of(new BigDecimal("1650.10")));
    assertThat(withBmv.latest(new ListingRef("MELI", "XNAS", null)))
        .map(ListingQuote::currency)
        .contains("USD");
  }

  @Test
  void otcListingsInDollarsUseTheUsChain() {
    when(usChain.getLatest("BMBOY")).thenReturn(Optional.of(new BigDecimal("15.57")));

    assertThat(service.latest(new ListingRef("BMBOY", "PINX", null)))
        .map(ListingQuote::currency)
        .contains("USD");
  }

  @Test
  void londonListingIsPricedByItsOwnChainAndRememberedUnderMicAndTicker() {
    ListingRef synt = new ListingRef("SYNT", "XLON", "GBX");
    when(quoteStore.findLast("XLON:SYNT")).thenReturn(Optional.empty());
    when(eodhd.latest(synt))
        .thenReturn(Optional.of(new ListingQuote(SYNTHOMER_GBP, "GBP", NOW, "eodhd")));

    Optional<ListingQuote> quote = service.latest(new ListingRef(" synt ", "xlon", "GBX"));

    assertThat(quote).map(ListingQuote::price).contains(SYNTHOMER_GBP);
    assertThat(quote).map(ListingQuote::currency).contains("GBP");
    ArgumentCaptor<StockQuote> saved = ArgumentCaptor.forClass(StockQuote.class);
    verify(quoteStore).saveLast(eq("XLON:SYNT"), saved.capture());
    assertThat(saved.getValue().price()).isEqualTo(SYNTHOMER_GBP);
    verifyNoInteractions(usChain, alphaVantage);
  }

  @Test
  void missingQuoteCurrencyDefaultsToPenceForLondon() {
    when(quoteStore.findLast("XLON:SYNT")).thenReturn(Optional.empty());
    when(eodhd.latest(new ListingRef("SYNT", "XLON", "GBX"))).thenReturn(Optional.empty());
    when(alphaVantage.latest(new ListingRef("SYNT", "XLON", "GBX"))).thenReturn(Optional.empty());

    service.latest(new ListingRef("SYNT", "XLON", null));

    verify(eodhd).latest(new ListingRef("SYNT", "XLON", "GBX"));
  }

  @Test
  void recentPriceIsReusedWithoutSpendingProviderQuota() {
    when(quoteStore.findLast("XLON:SYNT"))
        .thenReturn(
            Optional.of(
                new StockQuote(SYNTHOMER_GBP, NOW.minus(Duration.ofHours(1)), "eodhd", null)));

    assertThat(service.latest(new ListingRef("SYNT", "XLON", "GBX")))
        .map(ListingQuote::currency)
        .contains("GBP");
    verify(eodhd, never()).latest(any());
  }

  @Test
  void anUnknownFormatOrALimitMovesOnToTheNextProvider() {
    ListingRef synt = new ListingRef("SYNT", "XLON", "GBX");
    when(quoteStore.findLast("XLON:SYNT")).thenReturn(Optional.empty());
    when(eodhd.latest(synt)).thenThrow(new ExternalProviderRateLimitException("eodhd", "402"));
    when(alphaVantage.latest(synt))
        .thenReturn(Optional.of(new ListingQuote(SYNTHOMER_GBP, "GBP", NOW, "alphavantage")));

    assertThat(service.latest(synt)).map(ListingQuote::provider).contains("alphavantage");

    doThrow(new AlphaVantageInvalidSymbolException("Invalid API call")).when(eodhd).latest(synt);
    assertThat(service.latest(synt)).isPresent();
  }

  @Test
  void totalFailureServesTheLastKnownPrice() {
    ListingRef synt = new ListingRef("SYNT", "XLON", "GBX");
    when(quoteStore.findLast("XLON:SYNT"))
        .thenReturn(
            Optional.of(
                new StockQuote(SYNTHOMER_GBP, NOW.minus(Duration.ofDays(2)), "eodhd", null)));
    when(eodhd.latest(synt)).thenReturn(Optional.empty());
    when(alphaVantage.latest(synt)).thenThrow(new IllegalStateException("down"));

    assertThat(service.latest(synt)).map(ListingQuote::price).contains(SYNTHOMER_GBP);
    assertThat(
            meterRegistry
                .get("marketdata.listing.quote.served")
                .tag("source", "last_known_fallback")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void textThatIsNotATickerNeverReachesAProvider() {
    assertThat(service.latest(new ListingRef("drop table; --", "XLON", "GBX"))).isEmpty();
    assertThat(service.latest(new ListingRef("  ", "XLON", "GBX"))).isEmpty();
    verifyNoInteractions(eodhd, alphaVantage, usChain, quoteStore);
  }
}
