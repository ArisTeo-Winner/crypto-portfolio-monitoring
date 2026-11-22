package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound.databursatil;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.BmvMarketDataPort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.domain.model.BmvQuote;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.databursatil.BmvListingQuoteProvider;

import reactor.core.publisher.Mono;

/** Precios reales de DataBursatil del 2026-11-20: BIMBOA 71.78 MXN, WALMEX* 55.29 MXN. */
class BmvListingQuoteProviderTest {

  private static final Instant NOW = Instant.parse("2026-11-21T16:00:00Z");

  private final BmvMarketDataPort databursatil = mock(BmvMarketDataPort.class);
  private final BmvListingQuoteProvider provider =
      new BmvListingQuoteProvider(databursatil, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void onlyTheMexicanExchangeIsSupported() {
    assertThat(provider.supports("XMEX")).isTrue();
    assertThat(provider.supports("xmex")).isTrue();
    assertThat(provider.supports("XLON")).isFalse();
    assertThat(provider.supports(null)).isFalse();
  }

  @Test
  void anIssuerWithItsSeriesInTheTickerIsPricedInPesos() {
    when(databursatil.getQuotes(List.of("BIMBOA", "BIMBOA*"), "BMV"))
        .thenReturn(Mono.just(Map.of("BIMBOA", quote(71.78, 71.09))));

    Optional<ListingQuote> quote = provider.latest(new ListingRef("BIMBOA", "XMEX", "MXN"));

    assertThat(quote)
        .contains(new ListingQuote(new BigDecimal("71.78"), "MXN", NOW, "databursatil"));
  }

  @Test
  void aSingleSeriesIssuerIsFoundWithTheAsteriskInTheSameCall() {
    // La búsqueda entrega WALMEX; DataBursatil solo conoce WALMEX*.
    when(databursatil.getQuotes(List.of("WALMEX", "WALMEX*"), "BMV"))
        .thenReturn(Mono.just(Map.of("WALMEX*", quote(55.29, 55.29))));

    assertThat(provider.latest(new ListingRef("WALMEX", "XMEX", "MXN")))
        .map(ListingQuote::price)
        .contains(new BigDecimal("55.29"));
  }

  @Test
  void aTickerThatAlreadyHasTheAsteriskIsAskedAsIs() {
    when(databursatil.getQuotes(List.of("WALMEX*"), "BMV"))
        .thenReturn(Mono.just(Map.of("WALMEX*", quote(55.29, 55.29))));

    assertThat(provider.latest(new ListingRef("WALMEX*", "XMEX", "MXN"))).isPresent();
    verify(databursatil).getQuotes(List.of("WALMEX*"), "BMV");
  }

  @Test
  void withoutTradesTodayThePreviousCloseIsTheLastPrice() {
    when(databursatil.getQuotes(List.of("AMXB", "AMXB*"), "BMV"))
        .thenReturn(Mono.just(Map.of("AMXB", quote(0.0, 23.69))));

    assertThat(provider.latest(new ListingRef("AMXB", "XMEX", "MXN")))
        .map(ListingQuote::price)
        .contains(new BigDecimal("23.69"));
  }

  @Test
  void anUnknownIssuerOrAZeroPriceHasNoQuote() {
    when(databursatil.getQuotes(List.of("NOPE", "NOPE*"), "BMV")).thenReturn(Mono.just(Map.of()));
    when(databursatil.getQuotes(List.of("ZERO", "ZERO*"), "BMV"))
        .thenReturn(Mono.just(Map.of("ZERO", quote(0.0, 0.0))));

    assertThat(provider.latest(new ListingRef("NOPE", "XMEX", "MXN"))).isEmpty();
    assertThat(provider.latest(new ListingRef("ZERO", "XMEX", "MXN"))).isEmpty();
  }

  private static BmvQuote quote(double last, double previousClose) {
    return new BmvQuote(last, 0, previousClose, 0, 0, 0, 0, 0, 0, 0, "2026-11-20 14:16:00");
  }
}
