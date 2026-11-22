package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.IdType;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingOutcome;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingQuery;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingStatus;
import com.mx.cryptomonitor.asset.infrastructure.outbound.openfigi.OpenFigiAdapter;

/**
 * Valida contra la API real de OpenFIGI el mapeo en lote que usa la identidad de listados (ADR-0040
 * F2): un listado de EUA, uno de Londres y el listado del SIC encontrado por clase de acción. Corre
 * con OPENFIGI_API_KEY si existe; sin ella usa el endpoint público (25 peticiones por minuto, de
 * sobra para estas dos). Una sola petición por paso: no consume la cuota de otros tests.
 *
 * <p>Casos fijos verificados el 2026-11-20: MELI/US, SYNT/LN = Synthomer, y la clase de acción de
 * MELI en México = MELIN.
 */
class OpenFigiListingCredentialsIT {

  private static final String BASE_URL_DEFAULT = "https://api.openfigi.com";

  @Test
  void batchMappingAndShareClassLookupKeepTheirContract() {
    String baseUrl = System.getenv().getOrDefault("OPENFIGI_BASE_URL", BASE_URL_DEFAULT);
    String apiKey = System.getenv().getOrDefault("OPENFIGI_API_KEY", "");
    OpenFigiAdapter adapter =
        new OpenFigiAdapter(WebClient.builder().baseUrl(baseUrl).build(), apiKey, 10, 0);

    List<MappingOutcome> direct =
        adapter.map(
            List.of(
                new MappingQuery(IdType.TICKER, "MELI", "US"),
                new MappingQuery(IdType.TICKER, "SYNT", "LN")));

    assertThat(direct)
        .as("OpenFIGI respondio con error; con key, revisar que siga vigente (401/403)")
        .extracting(MappingOutcome::status)
        .containsExactly(MappingStatus.FOUND, MappingStatus.FOUND);
    assertThat(direct.get(0).identity().compositeFigi()).isEqualTo("BBG000GQPB11");
    assertThat(direct.get(0).identity().shareClassFigi()).isEqualTo("BBG001SM32G3");
    assertThat(direct.get(1).identity().name()).containsIgnoringCase("SYNTHOMER");

    MappingOutcome sic =
        adapter
            .map(List.of(new MappingQuery(IdType.SHARE_CLASS_FIGI, "BBG001SM32G3", "MM")))
            .get(0);

    assertThat(sic.status()).isEqualTo(MappingStatus.FOUND);
    assertThat(sic.identity().ticker()).isEqualTo("MELIN");
    assertThat(sic.identity().compositeFigi()).isEqualTo("BBG000K2KZP5");
  }
}
