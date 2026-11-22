package com.mx.cryptomonitor.unit.marketdata.infrastructure.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.application.port.out.StockQuoteProvider;
import com.mx.cryptomonitor.marketdata.domain.model.QuoteCurrencyScale;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.SuffixListingQuoteProvider;

/** Formato por bolsa y escala GBX → GBP en el borde (ADR-0040 F3). */
class SuffixListingQuoteProviderTest {

  private static final Instant NOW = Instant.parse("2026-11-20T21:00:00Z");

  private final StockQuoteProvider eodhd = mock(StockQuoteProvider.class);
  private final SuffixListingQuoteProvider provider =
      new SuffixListingQuoteProvider(
          eodhd, Map.of("XLON", "LSE"), Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void londonTickerTakesTheProviderSuffixAndPenceBecomePounds() {
    when(eodhd.providerName()).thenReturn("eodhd");
    // Respuesta real de EODHD para SYNT.LSE el 2026-11-20: close 102.6 (peniques, sin moneda)
    when(eodhd.getLatest("SYNT.LSE")).thenReturn(Optional.of(new BigDecimal("102.6")));

    Optional<ListingQuote> quote = provider.latest(new ListingRef("SYNT", "XLON", "GBX"));

    assertThat(quote).isPresent();
    assertThat(quote.get().price()).isEqualByComparingTo("1.026");
    assertThat(quote.get().currency()).isEqualTo("GBP");
    assertThat(quote.get().provider()).isEqualTo("eodhd");
    assertThat(quote.get().fetchedAt()).isEqualTo(NOW);
  }

  @Test
  void listingAlreadyQuotedInPoundsIsNotScaled() {
    when(eodhd.getLatest("ABC.LSE")).thenReturn(Optional.of(new BigDecimal("12.5")));

    ListingQuote quote = provider.latest(new ListingRef("ABC", "XLON", "GBP")).orElseThrow();

    assertThat(quote.price()).isEqualByComparingTo("12.5");
    assertThat(quote.currency()).isEqualTo("GBP");
  }

  @Test
  void bolsaWithoutAFormatIsNotSupported() {
    assertThat(provider.supports("xlon")).isTrue();
    assertThat(provider.supports("XMEX")).isFalse();
    assertThat(provider.supports(null)).isFalse();
    assertThat(provider.latest(new ListingRef("MELIN", "XMEX", "MXN"))).isEmpty();
    verify(eodhd, never()).getLatest(any());
  }

  @Test
  void scaleRulesCoverTheUsualSubunits() {
    assertThat(QuoteCurrencyScale.toSettlement(new BigDecimal("250"), "GBp"))
        .isEqualByComparingTo("2.5");
    assertThat(QuoteCurrencyScale.toSettlement(new BigDecimal("250"), "ZAc"))
        .isEqualByComparingTo("2.5");
    assertThat(QuoteCurrencyScale.toSettlement(new BigDecimal("250"), "USD"))
        .isEqualByComparingTo("250");
    assertThat(QuoteCurrencyScale.settlementCurrency("GBX")).isEqualTo("GBP");
    assertThat(QuoteCurrencyScale.settlementCurrency("ILA")).isEqualTo("ILS");
    assertThat(QuoteCurrencyScale.settlementCurrency("EUR")).isEqualTo("EUR");
    assertThat(QuoteCurrencyScale.settlementCurrency(null)).isNull();
  }
}
