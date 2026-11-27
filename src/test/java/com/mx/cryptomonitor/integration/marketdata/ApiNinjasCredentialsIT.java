package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Valida API_NINJAS_KEY y el contrato de {@code GET /v2/holidays} que consume {@code
 * ApiNinjasHolidaySource} (ADR-0042 F4): llave vigente, campos {@code date}/{@code name}/{@code
 * type}, y que México traiga juntas las dos categorías de las que depende el adaptador ({@code
 * PUBLIC_HOLIDAY} y {@code BANK_HOLIDAY}). Si deja de traer los días bancarios, la BMV perdería
 * Jueves y Viernes Santo, el 2 de noviembre y el 12 de diciembre.
 *
 * <p>Se omite si falta {@code API_NINJAS_KEY}. La llave va en el header {@code X-Api-Key}; los
 * mensajes de falla no incluyen {@code ex.getMessage()}.
 */
class ApiNinjasCredentialsIT {

  @Test
  void mexicoCurrentYearMatchesTheContractTheAdapterReads() {
    String apiKey = System.getenv("API_NINJAS_KEY");
    Assumptions.assumeTrue(
        StringUtils.hasText(apiKey),
        "API_NINJAS_KEY no esta configurado en el entorno, se omite la validacion contra la API real");
    String baseUrl = System.getenv("API_NINJAS_URL");
    WebClient webClient =
        WebClient.builder()
            .baseUrl(StringUtils.hasText(baseUrl) ? baseUrl : "https://api.api-ninjas.com")
            .build();

    List<Map<String, Object>> rows = null;
    try {
      rows =
          webClient
              .get()
              .uri(uri -> uri.path("/v2/holidays").queryParam("country", "MX").build())
              .header("X-Api-Key", apiKey)
              .retrieve()
              .bodyToMono(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
              .timeout(Duration.ofSeconds(10))
              .block();
    } catch (WebClientResponseException ex) {
      int status = ex.getStatusCode().value();
      if (status == 401 || status == 403) {
        fail(
            "API Ninjas rechazo API_NINJAS_KEY con HTTP "
                + status
                + " para /v2/holidays: llave invalida o revocada.");
      }
      fail("API Ninjas respondio HTTP " + status + " para /v2/holidays.");
      return;
    } catch (RuntimeException ex) {
      fail("No se pudo contactar a API Ninjas /v2/holidays: " + ex.getClass().getSimpleName());
      return;
    }

    int year = LocalDate.now().getYear();
    assertThat(rows).as("API Ninjas /v2/holidays?country=MX devolvio vacio").isNotEmpty();
    assertThat(rows)
        .allSatisfy(
            row -> {
              assertThat(row.get("date")).isNotNull();
              assertThat(row.get("name")).isNotNull();
              assertThat(row.get("type")).isNotNull();
            });
    assertThat(rows)
        .as("Debe traer festivos oficiales del año en curso")
        .anyMatch(
            r ->
                "PUBLIC_HOLIDAY".equals(r.get("type"))
                    && String.valueOf(r.get("date")).startsWith(String.valueOf(year)));
    assertThat(rows)
        .as("Debe traer días bancarios: sin ellos la BMV pierde Semana Santa, 2-nov y 12-dic")
        .anyMatch(r -> "BANK_HOLIDAY".equals(r.get("type")));
  }
}
