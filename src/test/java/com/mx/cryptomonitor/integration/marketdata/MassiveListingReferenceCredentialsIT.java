package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceOutcome;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceStatus;
import com.mx.cryptomonitor.asset.infrastructure.outbound.massive.MassiveListingReferenceAdapter;

/**
 * Valida MASSIVE_API_KEY/API_MASSIVE_BASE_URL contra la referencia de listados real de Massive
 * (ADR-0040 F2): llave vigente y contrato de {@code /v3/reference/tickers/{ticker}} ({@code
 * composite_figi}, {@code share_class_figi}, {@code primary_exchange}). Se omite (no falla) si
 * faltan la llave o la URL en el entorno.
 *
 * <p>Casos fijos: MELI cotiza en NASDAQ con FIGIs conocidos; SYNT ya no tiene listado vigente.
 */
class MassiveListingReferenceCredentialsIT {

  private MassiveListingReferenceAdapter adapter;

  @BeforeEach
  void setUp() {
    String apiKey = System.getenv("MASSIVE_API_KEY");
    String baseUrl = System.getenv("API_MASSIVE_BASE_URL");
    Assumptions.assumeTrue(
        StringUtils.hasText(apiKey) && StringUtils.hasText(baseUrl),
        "MASSIVE_API_KEY o API_MASSIVE_BASE_URL no estan configurados en el entorno, se omite la"
            + " validacion contra la API real");
    adapter = new MassiveListingReferenceAdapter(WebClient.builder().build(), baseUrl, apiKey);
  }

  @Test
  void activeListingCarriesFigisAndPrimaryExchange() {
    ReferenceOutcome meli = adapter.lookup("MELI");

    assertThat(meli.status())
        .as("Massive debe reconocer MELI; ERROR suele ser llave invalida (401/403) o cuota")
        .isEqualTo(ReferenceStatus.FOUND);
    assertThat(meli.compositeFigi()).isEqualTo("BBG000GQPB11");
    assertThat(meli.shareClassFigi()).isEqualTo("BBG001SM32G3");
    assertThat(meli.primaryMic()).isEqualTo("XNAS");
  }

  @Test
  void delistedTickerHasNoCurrentListing() {
    assertThat(adapter.lookup("SYNT").status()).isEqualTo(ReferenceStatus.NOT_FOUND);
  }
}
