package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort.ListingLookup;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort.ListingState;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.massive.MassiveTickerReferenceAdapter;

/**
 * Valida MASSIVE_API_KEY/API_MASSIVE_BASE_URL contra la referencia de tickers real de Massive
 * (ADR-0040 F1): llave vigente y contrato JSON de {@code /v3/reference/tickers}. Se omite (no
 * falla) si faltan la llave o la URL en el entorno.
 *
 * <p>Casos fijos: AAPL cotiza; SYNT (Syntel Inc.) fue dada de baja en NASDAQ el 2018-10-10.
 */
class MassiveTickerReferenceCredentialsIT {

  private MassiveTickerReferenceAdapter adapter;

  @BeforeEach
  void setUp() {
    String apiKey = System.getenv("MASSIVE_API_KEY");
    String baseUrl = System.getenv("API_MASSIVE_BASE_URL");
    Assumptions.assumeTrue(
        StringUtils.hasText(apiKey) && StringUtils.hasText(baseUrl),
        "MASSIVE_API_KEY o API_MASSIVE_BASE_URL no estan configurados en el entorno, se omite la"
            + " validacion contra la API real");
    adapter = new MassiveTickerReferenceAdapter(WebClient.builder().build(), baseUrl, apiKey);
  }

  @Test
  void activeTickerIsReportedActive() {
    assertThat(adapter.lookup("AAPL").state()).isEqualTo(ListingState.ACTIVE);
  }

  @Test
  void delistedTickerIsReportedWithItsDelistingDate() {
    ListingLookup lookup = adapter.lookup("SYNT");

    assertThat(lookup.state()).isEqualTo(ListingState.DELISTED);
    assertThat(lookup.delistedOn()).isEqualTo(LocalDate.of(2018, 10, 10));
  }
}
