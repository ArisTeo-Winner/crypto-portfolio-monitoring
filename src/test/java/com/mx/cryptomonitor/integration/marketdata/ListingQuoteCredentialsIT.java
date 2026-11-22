package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.infrastructure.configuration.DataBursatilProperties;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.QuoteFreshness;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.SuffixListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.alphavantage.AlphaVantageAdapter;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.databursatil.BmvListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.databursatil.DataBursatilAdapter;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.eodhd.EodhdAdapter;

/**
 * Precio de un listado de Londres contra las APIs reales (ADR-0040 F3): EODHD {@code SYNT.LSE} y
 * AlphaVantage {@code SYNT.LON} responden en peniques; el borde debe entregarlo en libras. Una
 * consulta por proveedor (EODHD free = 20/día, AlphaVantage free = 25/día). Cada caso se omite si
 * falta su llave.
 *
 * <p>Synthomer cotizaba alrededor de 100 peniques en noviembre de 2026: en libras debe quedar entre
 * 0.05 y 50, lejos de los 102.6 que significarían que no se escaló.
 */
class ListingQuoteCredentialsIT {

  private static final ListingRef SYNTHOMER = new ListingRef("SYNT", "XLON", "GBX");

  @Test
  void eodhdLondonQuoteArrivesInPounds() {
    String token = System.getenv("EODHD_API_TOKEN");
    Assumptions.assumeTrue(StringUtils.hasText(token), "EODHD_API_TOKEN no esta configurado");
    String baseUrl = System.getenv().getOrDefault("EODHD_BASE_URL", "https://eodhd.com");
    EodhdAdapter eodhd =
        new EodhdAdapter(WebClient.builder().build(), baseUrl, token, ".US", freshness());

    assertPounds(
        new SuffixListingQuoteProvider(eodhd, Map.of("XLON", "LSE"), Clock.systemUTC())
            .latest(SYNTHOMER));
  }

  @Test
  void alphaVantageLondonQuoteArrivesInPounds() {
    String key = System.getenv("ALPHAVANTAGE_API_KEY");
    Assumptions.assumeTrue(StringUtils.hasText(key), "ALPHAVANTAGE_API_KEY no esta configurada");
    String baseUrl =
        System.getenv().getOrDefault("API_ALPHAVANTAGE_BASE_URL", "https://www.alphavantage.co");
    AlphaVantageAdapter alphaVantage =
        new AlphaVantageAdapter(WebClient.builder().build(), baseUrl, key, freshness());

    assertPounds(
        new SuffixListingQuoteProvider(alphaVantage, Map.of("XLON", "LON"), Clock.systemUTC())
            .latest(SYNTHOMER));
  }

  /**
   * BMV con DataBursatil (ADR-0041): BIMBOA lleva la serie en el ticker y WALMEX es de serie única
   * ({@code WALMEX*} en DataBursatil). Las dos deben salir en pesos, entre 1 y 1,000 MXN.
   */
  @Test
  void dataBursatilMexicanQuoteArrivesInPesosForBothSeriesForms() {
    String token = System.getenv("DATABURSATIL_TOKEN");
    Assumptions.assumeTrue(StringUtils.hasText(token), "DATABURSATIL_TOKEN no esta configurado");
    String baseUrl =
        System.getenv().getOrDefault("DATABURSATIL_BASE_URL", "https://api.databursatil.com");
    BmvListingQuoteProvider bmv =
        new BmvListingQuoteProvider(
            new DataBursatilAdapter(
                WebClient.builder().baseUrl(baseUrl).build(),
                new DataBursatilProperties(baseUrl, token)),
            Clock.systemUTC());

    for (String ticker : new String[] {"BIMBOA", "WALMEX"}) {
      Optional<ListingQuote> quote = bmv.latest(new ListingRef(ticker, "XMEX", "MXN"));
      assertThat(quote)
          .as("Sin precio de %s en la BMV: token o formato de serie", ticker)
          .isPresent();
      assertThat(quote.get().currency()).isEqualTo("MXN");
      assertThat(quote.get().price()).isBetween(BigDecimal.ONE, new BigDecimal("1000"));
    }

    // MELI del SIC en la BMV (comprobante GBM "MELI N"): el ticker local al que se traduce MELI.
    Optional<ListingQuote> melin = bmv.latest(new ListingRef("MELIN", "XMEX", "MXN"));
    assertThat(melin).as("Sin precio de MELIN en la BMV").isPresent();
    assertThat(melin.get().currency()).isEqualTo("MXN");
    assertThat(melin.get().price()).isGreaterThan(new BigDecimal("1000"));
  }

  private static QuoteFreshness freshness() {
    return QuoteFreshness.of(Clock.systemUTC(), Duration.ofDays(10));
  }

  private static void assertPounds(Optional<ListingQuote> quote) {
    assertThat(quote)
        .as("Sin precio de SYNT en Londres: cuota diaria agotada o formato de bolsa cambiado")
        .isPresent();
    assertThat(quote.get().currency()).isEqualTo("GBP");
    assertThat(quote.get().price()).isBetween(new BigDecimal("0.05"), new BigDecimal("50"));
  }
}
