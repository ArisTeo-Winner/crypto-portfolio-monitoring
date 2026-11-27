package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.util.UriBuilder;

/**
 * Valida FMP_API_KEY y el contrato de {@code GET /stable/holidays-by-exchange} que consume {@code
 * FmpHolidayCalendarSource} (ADR-0042 F1). Además vigila los dos comportamientos de FMP de los que
 * depende el adaptador: que {@code from} excluye su propio día y que sin rango no trae festivos
 * futuros. Si FMP los cambia, este test avisa.
 *
 * <p>Se omite si falta {@code FMP_API_KEY}. Los mensajes de falla nunca incluyen la URL ni {@code
 * ex.getMessage()}: el {@code apikey} viaja en la query.
 */
class FmpHolidaysCredentialsIT {

  private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_TYPE =
      new ParameterizedTypeReference<>() {};

  private String apiKey;
  private WebClient webClient;

  @BeforeEach
  void setUp() {
    apiKey = System.getenv("FMP_API_KEY");
    Assumptions.assumeTrue(
        StringUtils.hasText(apiKey),
        "FMP_API_KEY no esta configurado en el entorno, se omite la validacion contra la API real");
    String baseUrl = System.getenv("FMP_BASE_URL");
    webClient =
        WebClient.builder()
            .baseUrl(StringUtils.hasText(baseUrl) ? baseUrl : "https://financialmodelingprep.com")
            .build();
  }

  @Test
  void mexAndNyseMatchTheContractTheAdapterReads() {
    List<Map<String, Object>> mex = call("MEX", "2026-01-01", "2026-12-31");
    assertThat(mex)
        .as("FMP MEX 2026 debe traer festivos con date/name/isClosed=true")
        .isNotEmpty()
        .anySatisfy(
            row -> {
              assertThat(row.get("date")).isEqualTo("2026-11-02");
              assertThat(row.get("isClosed")).isEqualTo(Boolean.TRUE);
              assertThat(row.get("name")).isNotNull();
            });

    List<Map<String, Object>> nyse = call("NYSE", "2026-11-01", "2026-12-31");
    assertThat(nyse)
        .as("FMP NYSE debe marcar el medio día con adjCloseTime y isFullyClosed=false")
        .anySatisfy(
            row -> {
              assertThat(row.get("adjCloseTime")).isEqualTo("13:00");
              assertThat(row.get("isFullyClosed")).isEqualTo(Boolean.FALSE);
            });
  }

  @Test
  void fromExcludesItsOwnDaySoTheAdapterAsksFromTheDayBefore() {
    assertThat(dates(call("MEX", "2015-05-01", "2015-05-31")))
        .as("FMP volvió a incluir el día de 'from': revisar el desfase de FmpHolidayCalendarSource")
        .doesNotContain("2015-05-01");
    assertThat(dates(call("MEX", "2015-04-30", "2015-05-31"))).contains("2015-05-01");
  }

  @Test
  void withoutRangeThereAreNoFutureHolidaysSoTheAdapterAlwaysSendsOne() {
    List<String> dates = dates(request(uri -> uri.queryParam("exchange", "MEX")));

    assertThat(dates)
        .as("Sin rango FMP solo da los últimos 12 meses; si ahora trae futuros, revisar ADR-0042")
        .allMatch(d -> !LocalDate.parse(d).isAfter(LocalDate.now().plusDays(1)));
  }

  private List<Map<String, Object>> call(String exchange, String from, String to) {
    return request(
        uri -> uri.queryParam("exchange", exchange).queryParam("from", from).queryParam("to", to));
  }

  private List<Map<String, Object>> request(Function<UriBuilder, UriBuilder> params) {
    try {
      List<Map<String, Object>> rows =
          webClient
              .get()
              .uri(
                  uri ->
                      params
                          .apply(uri.path("/stable/holidays-by-exchange"))
                          .queryParam("apikey", apiKey)
                          .build())
              .retrieve()
              .bodyToMono(LIST_TYPE)
              .timeout(Duration.ofSeconds(15))
              .block();
      return rows == null ? List.of() : rows;
    } catch (WebClientResponseException ex) {
      int status = ex.getStatusCode().value();
      if (status == 401 || status == 403) {
        fail(
            "FMP rechazo FMP_API_KEY con HTTP "
                + status
                + " para /stable/holidays-by-exchange: key invalida/revocada o plan sin festivos.");
      }
      fail("FMP respondio HTTP " + status + " para /stable/holidays-by-exchange.");
      return List.of();
    } catch (RuntimeException ex) {
      fail(
          "No se pudo contactar a FMP /stable/holidays-by-exchange: "
              + ex.getClass().getSimpleName());
      return List.of();
    }
  }

  private static List<String> dates(List<Map<String, Object>> rows) {
    return rows.stream().map(r -> String.valueOf(r.get("date"))).toList();
  }
}
