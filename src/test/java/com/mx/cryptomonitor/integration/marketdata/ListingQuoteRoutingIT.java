package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.mx.cryptomonitor.asset.domain.model.FigiStatus;
import com.mx.cryptomonitor.asset.domain.model.SecurityListingEntity;
import com.mx.cryptomonitor.asset.domain.repository.SecurityListingRepository;
import com.mx.cryptomonitor.integration.support.InfraIntegrationTest;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.application.port.out.StockQuoteProvider;

/**
 * Ruteo de precio por bolsa con el contexto real y Redis real (ADR-0040 F3). Un proveedor de prueba
 * ("london-fake", configurado como cualquier otro por propiedades) responde 102.6 peniques para
 * {@code SYNT.LSE}, igual que EODHD el 2026-11-20, y el precio de compra de {@code MELIN.MX} del
 * comprobante GBM "MELI N" (ADR-0041).
 */
@SpringBootTest(properties = "spring.main.lazy-initialization=true")
@ActiveProfiles("test")
class ListingQuoteRoutingIT extends InfraIntegrationTest {

  private static final AtomicInteger LONDON_CALLS = new AtomicInteger();

  @Autowired private ListingQuotePort listingQuotes;
  @Autowired private StringRedisTemplate redis;
  @Autowired private SecurityListingRepository securityListings;

  @DynamicPropertySource
  static void londonProvider(DynamicPropertyRegistry registry) {
    registry.add("marketdata.quote.last-known.enabled", () -> "true");
    registry.add("marketdata.listing.providers", () -> "london-fake");
    registry.add("marketdata.listing.format.london-fake", () -> "XLON:LSE,XMEX:MX");
    registry.add("marketdata.listing.routed-mics", () -> "XLON");
    registry.add("marketdata.listing.quote-only-mics", () -> "XMEX");
    // Sin DataBursatil: la BMV la contesta el proveedor de prueba, sin salir a la red.
    registry.add("databursatil.token", () -> "");
  }

  @TestConfiguration
  static class LondonProviderConfig {
    @Bean
    StockQuoteProvider londonFakeProvider() {
      return new StockQuoteProvider() {
        @Override
        public String providerName() {
          return "london-fake";
        }

        @Override
        public Optional<BigDecimal> getLatest(String symbol) {
          LONDON_CALLS.incrementAndGet();
          return switch (symbol) {
            case "SYNT.LSE" -> Optional.of(new BigDecimal("102.6"));
            case "MELIN.MX" -> Optional.of(new BigDecimal("31562.38"));
            default -> Optional.empty();
          };
        }

        @Override
        public Optional<BigDecimal> getHistorical(String symbol, LocalDate date) {
          return Optional.empty();
        }
      };
    }
  }

  @BeforeEach
  void clean() {
    redis.delete("marketdata:quote:last:XLON:SYNT");
    redis.delete("marketdata:quote:last:XMEX:MELIN");
    LONDON_CALLS.set(0);
  }

  @Test
  void londonListingIsPricedInPoundsStoredUnderMicAndTickerAndReused() {
    ListingQuote first = listingQuotes.latest(new ListingRef("SYNT", "XLON", null)).orElseThrow();

    assertThat(first.price()).isEqualByComparingTo("1.026");
    assertThat(first.currency()).isEqualTo("GBP");
    assertThat(first.provider()).isEqualTo("london-fake");

    Map<Object, Object> stored = redis.opsForHash().entries("marketdata:quote:last:XLON:SYNT");
    assertThat(stored).isNotEmpty();
    assertThat(redis.hasKey("marketdata:quote:last:SYNT")).isFalse();

    ListingQuote second = listingQuotes.latest(new ListingRef("SYNT", "XLON", "GBX")).orElseThrow();
    assertThat(second.price()).isEqualByComparingTo("1.026");
    assertThat(LONDON_CALLS.get()).as("el segundo pedido sale del registro, sin consultar").isOne();
  }

  @Test
  void aSicStockAskedAsMeliOnTheMexicanExchangeIsQuotedAsMelin() {
    OffsetDateTime now = OffsetDateTime.now();
    securityListings.findByTickerAndCompositeCode("MELI", "MM").ifPresent(securityListings::delete);
    // Lo que deja la identidad de listados (ADR-0040 F2) al resolver la compra de MELI en pesos.
    securityListings.save(
        SecurityListingEntity.builder()
            .ticker("MELI")
            .compositeCode("MM")
            .mic("XMEX")
            .quoteCurrency("MXN")
            .localTicker("MELIN")
            .figiStatus(FigiStatus.RESOLVED)
            .createdAt(now)
            .updatedAt(now)
            .build());

    ListingQuote quote = listingQuotes.latest(new ListingRef("MELI", "XMEX", null)).orElseThrow();

    assertThat(quote.price()).isEqualByComparingTo("31562.38");
    assertThat(quote.currency()).isEqualTo("MXN");
    assertThat(redis.hasKey("marketdata:quote:last:XMEX:MELIN")).isTrue();
    assertThat(listingQuotes.routes("XMEX")).as("la valuación no cambia").isFalse();
  }

  @Test
  void unroutedMarketsAreNotSentToTheLondonChain() {
    assertThat(listingQuotes.routes("XLON")).isTrue();
    assertThat(listingQuotes.routes("XMEX")).isFalse();
    assertThat(listingQuotes.routes("XNAS")).isFalse();
  }
}
