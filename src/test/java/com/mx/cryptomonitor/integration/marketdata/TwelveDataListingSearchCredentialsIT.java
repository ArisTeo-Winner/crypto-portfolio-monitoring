package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort.ListingCandidate;
import com.mx.cryptomonitor.asset.infrastructure.outbound.twelvedata.TwelveDataListingSearchAdapter;

/**
 * Contrato de TwelveData {@code /symbol_search} contra la API real (ADR-0041). Se llama sin API key
 * a propósito: si TwelveData empieza a pedirla, este test es el que avisa (la búsqueda caería en
 * silencio al catálogo local).
 *
 * <p>"BIMB" debe traer BIMBOA de la BMV en pesos y BMBOY de OTC en dólares, con MIC y moneda: son
 * los campos que deciden cómo se cotiza el listado y en qué moneda se registra la operación.
 */
class TwelveDataListingSearchCredentialsIT {

  @Test
  void searchReturnsListingsWithExchangeAndCurrencyWithoutApiKey() {
    String baseUrl =
        System.getenv().getOrDefault("API_TWELVEDATA_BASE_URL", "https://api.twelvedata.com");
    TwelveDataListingSearchAdapter adapter =
        new TwelveDataListingSearchAdapter(WebClient.builder().baseUrl(baseUrl).build(), true);

    Optional<List<ListingCandidate>> result = adapter.search("BIMB");

    assertThat(result)
        .as("TwelveData symbol_search no respondio sin API key: revisar si ahora la exige")
        .isPresent();
    assertThat(result.get())
        .as("Contrato de symbol_search cambiado: symbol, mic_code o currency")
        .anySatisfy(
            listing -> {
              assertThat(listing.symbol()).isEqualTo("BIMBOA");
              assertThat(listing.mic()).isEqualTo("XMEX");
              assertThat(listing.currency()).isEqualTo("MXN");
            })
        .anySatisfy(
            listing -> {
              assertThat(listing.symbol()).isEqualTo("BMBOY");
              assertThat(listing.mic()).isEqualTo("PINX");
              assertThat(listing.currency()).isEqualTo("USD");
            });
  }
}
