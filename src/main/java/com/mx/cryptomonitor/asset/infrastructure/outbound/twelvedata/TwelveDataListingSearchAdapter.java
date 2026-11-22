package com.mx.cryptomonitor.asset.infrastructure.outbound.twelvedata;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort;

import lombok.extern.slf4j.Slf4j;

/**
 * TwelveData {@code GET /symbol_search} (ADR-0041): listados de todas las bolsas con MIC y moneda.
 *
 * <p>Se llama sin API key. El endpoint es público (verificado el 2026-11-21) y así la búsqueda, que
 * se dispara mientras el usuario escribe, no gasta la cuota de la llave (8 consultas por minuto en
 * plan gratuito) que usa la cadena de históricos. Si TwelveData empezara a pedirla, la búsqueda cae
 * al catálogo local y nada más se rompe.
 */
@Component
@Slf4j
public class TwelveDataListingSearchAdapter implements ListingSearchPort {

  private static final Duration TIMEOUT = Duration.ofSeconds(4);
  private static final int OUTPUT_SIZE = 30;

  private final WebClient webClient;
  private final boolean enabled;

  /**
   * @param enabled false en tests: la búsqueda queda en el catálogo local sin salir a la red
   */
  public TwelveDataListingSearchAdapter(
      @Qualifier("twelveDataSearchWebClient") WebClient webClient,
      @Value("${asset.listing-search.enabled:true}") boolean enabled) {
    this.webClient = webClient;
    this.enabled = enabled;
  }

  @Override
  public Optional<List<ListingCandidate>> search(String query) {
    if (!enabled) {
      return Optional.empty();
    }
    try {
      SymbolSearchPayload payload =
          webClient
              .get()
              .uri(
                  uriBuilder ->
                      uriBuilder
                          .path("/symbol_search")
                          .queryParam("symbol", query)
                          .queryParam("outputsize", OUTPUT_SIZE)
                          .build())
              .retrieve()
              .bodyToMono(SymbolSearchPayload.class)
              .timeout(TIMEOUT)
              .block();
      if (payload == null || !"ok".equalsIgnoreCase(payload.status())) {
        log.warn(
            "TwelveData symbol_search respondio sin datos: status={}",
            payload == null ? null : payload.status());
        return Optional.empty();
      }
      List<SymbolSearchItem> data = payload.data() == null ? List.of() : payload.data();
      return Optional.of(
          data.stream()
              .filter(Objects::nonNull)
              .filter(item -> item.symbol() != null && item.micCode() != null)
              .map(
                  item ->
                      new ListingCandidate(
                          item.symbol().trim(),
                          item.instrumentName(),
                          item.exchange(),
                          item.micCode().trim(),
                          item.currency(),
                          item.instrumentType()))
              .toList());
    } catch (WebClientResponseException ex) {
      log.warn("TwelveData symbol_search fallo: HTTP {}", ex.getStatusCode().value());
      return Optional.empty();
    } catch (RuntimeException ex) {
      log.warn("TwelveData symbol_search fallo: {}", ex.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  record SymbolSearchPayload(List<SymbolSearchItem> data, String status) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record SymbolSearchItem(
      String symbol,
      @JsonProperty("instrument_name") String instrumentName,
      String exchange,
      @JsonProperty("mic_code") String micCode,
      String currency,
      @JsonProperty("instrument_type") String instrumentType) {}
}
