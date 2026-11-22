package com.mx.cryptomonitor.asset.infrastructure.outbound.massive;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort;

import lombok.extern.slf4j.Slf4j;

/**
 * {@code GET /v3/reference/tickers/{ticker}} de Massive (ADR-0040 F2), solo EUA. Trae {@code
 * composite_figi}, {@code share_class_figi} y {@code primary_exchange} (MIC). 404 = no hay listado
 * vigente con ese ticker.
 *
 * <p>Es el mismo endpoint que usa {@code marketdata} para detectar bajas (F1), pero {@code asset}
 * no puede depender de {@code marketdata} sin formar un ciclo de módulos, así que tiene su propio
 * cliente. La llave viaja como query param; la URL nunca se registra en logs.
 */
@Slf4j
public class MassiveListingReferenceAdapter implements UsListingReferencePort {

  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};

  private final WebClient webClient;
  private final String baseUrl;
  private final String apiKey;

  public MassiveListingReferenceAdapter(WebClient webClient, String baseUrl, String apiKey) {
    this.webClient = webClient;
    this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
    this.apiKey = apiKey;
  }

  @Override
  public ReferenceOutcome lookup(String ticker) {
    String symbol = ticker.trim().toUpperCase(Locale.ROOT);
    String url = baseUrl + "/v3/reference/tickers/" + symbol + "?apiKey=" + apiKey;
    Fetch fetch;
    try {
      fetch =
          webClient
              .get()
              .uri(url)
              .exchangeToMono(
                  response -> {
                    int status = response.statusCode().value();
                    if (response.statusCode().is2xxSuccessful()) {
                      return response.bodyToMono(JSON).map(Fetch::ok).defaultIfEmpty(Fetch.ERROR);
                    }
                    if (status == 404) {
                      return response.releaseBody().thenReturn(Fetch.NOT_FOUND);
                    }
                    log.warn("Massive reference respondio HTTP {} para {}", status, symbol);
                    return response.releaseBody().thenReturn(Fetch.ERROR);
                  })
              .timeout(TIMEOUT)
              .block();
    } catch (RuntimeException ex) {
      log.warn(
          "No se pudo consultar Massive reference para {}: {}",
          symbol,
          ex.getClass().getSimpleName());
      return ReferenceOutcome.error();
    }
    if (fetch == null || fetch.status() == ReferenceStatus.ERROR) {
      return ReferenceOutcome.error();
    }
    if (fetch.status() == ReferenceStatus.NOT_FOUND) {
      return ReferenceOutcome.notFound();
    }
    Map<String, Object> result = asMap(fetch.body().get("results"));
    if (result == null || Boolean.FALSE.equals(result.get("active"))) {
      return ReferenceOutcome.notFound();
    }
    String composite = text(result.get("composite_figi"));
    String shareClass = text(result.get("share_class_figi"));
    String primaryMic = text(result.get("primary_exchange"));
    return new ReferenceOutcome(
        ReferenceStatus.FOUND, composite, shareClass, primaryMic, text(result.get("name")));
  }

  private record Fetch(ReferenceStatus status, Map<String, Object> body) {
    static final Fetch NOT_FOUND = new Fetch(ReferenceStatus.NOT_FOUND, null);
    static final Fetch ERROR = new Fetch(ReferenceStatus.ERROR, null);

    static Fetch ok(Map<String, Object> body) {
      return new Fetch(ReferenceStatus.FOUND, body);
    }
  }

  private static String text(Object value) {
    if (value == null) {
      return null;
    }
    String s = String.valueOf(value).trim();
    return s.isEmpty() ? null : s;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object value) {
    return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
  }
}
