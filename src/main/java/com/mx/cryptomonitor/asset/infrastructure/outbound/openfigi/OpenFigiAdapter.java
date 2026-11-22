package com.mx.cryptomonitor.asset.infrastructure.outbound.openfigi;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort;

import lombok.extern.slf4j.Slf4j;

/**
 * Adaptador OpenFIGI {@code POST /v3/mapping} (ADR-0019): traduce TICKER (+ exchCode) a FIGI
 * canonico (compositeFIGI / shareClassFIGI) y metadata estatica. Solo identidad; sin precios ni
 * corporate actions. La API key viaja en el header {@code X-OPENFIGI-APIKEY} (opcional: el endpoint
 * publico responde sin ella con rate-limit mas estricto); nunca se loggea.
 */
@Component
@Slf4j
public class OpenFigiAdapter implements InstrumentIdentityPort {

  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

  private final WebClient webClient;
  private final String apiKey;
  private final int batchSize;
  private final long delayBetweenBatchesMs;

  public OpenFigiAdapter(WebClient webClient, String apiKey) {
    this(webClient, apiKey, 10, 0);
  }

  /**
   * @param batchSize consultas por petición: 10 sin key, 100 con key (límites de OpenFIGI)
   * @param delayBetweenBatchesMs pausa entre peticiones de un mismo lote, para no pasar el límite
   *     por minuto
   */
  @Autowired
  public OpenFigiAdapter(
      @Qualifier("openFigiWebClient") WebClient webClient,
      @Value("${openfigi.api-key:}") String apiKey,
      @Value("${openfigi.batch-size:10}") int batchSize,
      @Value("${openfigi.rate-limit.delay-ms:2500}") long delayBetweenBatchesMs) {
    this.webClient = webClient;
    this.apiKey = apiKey;
    this.batchSize = Math.max(1, batchSize);
    this.delayBetweenBatchesMs = Math.max(0, delayBetweenBatchesMs);
  }

  @Override
  public List<MappingOutcome> map(List<MappingQuery> queries) {
    if (queries == null || queries.isEmpty()) {
      return List.of();
    }
    List<MappingOutcome> outcomes = new ArrayList<>(queries.size());
    for (int from = 0; from < queries.size(); from += batchSize) {
      if (from > 0) {
        pause();
      }
      List<MappingQuery> chunk = queries.subList(from, Math.min(from + batchSize, queries.size()));
      outcomes.addAll(mapChunk(chunk));
    }
    return outcomes;
  }

  private List<MappingOutcome> mapChunk(List<MappingQuery> chunk) {
    List<MappingJob> jobs = chunk.stream().map(OpenFigiAdapter::toJob).toList();
    List<MappingResult> results;
    try {
      results = post(jobs);
    } catch (WebClientResponseException ex) {
      log.warn(
          "OpenFIGI mapping en lote fallo ({} consultas): HTTP {}",
          chunk.size(),
          ex.getStatusCode());
      return errors(chunk.size());
    } catch (RuntimeException ex) {
      log.warn(
          "OpenFIGI mapping en lote fallo ({} consultas): {}",
          chunk.size(),
          ex.getClass().getSimpleName());
      return errors(chunk.size());
    }
    if (results == null || results.size() != chunk.size()) {
      log.warn(
          "OpenFIGI devolvio {} resultados para {} consultas; se reintenta despues",
          results == null ? 0 : results.size(),
          chunk.size());
      return errors(chunk.size());
    }
    List<MappingOutcome> outcomes = new ArrayList<>(chunk.size());
    for (int i = 0; i < chunk.size(); i++) {
      outcomes.add(toOutcome(chunk.get(i), results.get(i)));
    }
    return outcomes;
  }

  private List<MappingResult> post(Object body) {
    WebClient.RequestBodySpec spec =
        webClient.post().uri("/v3/mapping").contentType(MediaType.APPLICATION_JSON);
    if (apiKey != null && !apiKey.isBlank()) {
      spec = spec.header("X-OPENFIGI-APIKEY", apiKey);
    }
    return spec.bodyValue(body)
        .retrieve()
        .bodyToMono(new ParameterizedTypeReference<List<MappingResult>>() {})
        .timeout(REQUEST_TIMEOUT)
        .block();
  }

  private static MappingJob toJob(MappingQuery query) {
    String idType =
        query.idType() == IdType.SHARE_CLASS_FIGI ? "ID_BB_GLOBAL_SHARE_CLASS_LEVEL" : "TICKER";
    String value = query.value() == null ? "" : query.value().trim().toUpperCase(Locale.ROOT);
    String exch =
        (query.exchCode() == null || query.exchCode().isBlank())
            ? null
            : query.exchCode().trim().toUpperCase(Locale.ROOT);
    return new MappingJob(idType, value, exch);
  }

  /**
   * Un {@code error} por consulta de OpenFIGI es de validación del dato (ticker mal formado, por
   * ejemplo): reintentar pronto no lo arregla, así que cuenta como "no existe".
   */
  private static MappingOutcome toOutcome(MappingQuery query, MappingResult result) {
    if (result == null) {
      return MappingOutcome.error();
    }
    if (result.error() != null) {
      log.warn(
          "OpenFIGI rechazo la consulta {}:{} (exch={}): {}",
          query.idType(),
          query.value(),
          query.exchCode(),
          result.error());
      return MappingOutcome.notFound();
    }
    if (result.data() == null || result.data().isEmpty()) {
      return MappingOutcome.notFound();
    }
    String wantedExch = query.exchCode() == null ? null : query.exchCode().toUpperCase(Locale.ROOT);
    FigiRecord record =
        result.data().stream()
            .filter(r -> r != null && wantedExch != null && wantedExch.equals(r.exchCode()))
            .findFirst()
            .orElse(result.data().get(0));
    if (record == null || (isBlank(record.shareClassFigi()) && isBlank(record.compositeFigi()))) {
      return MappingOutcome.notFound();
    }
    return MappingOutcome.found(
        new InstrumentIdentity(
            record.compositeFigi(),
            record.shareClassFigi(),
            record.securityType(),
            record.marketSector(),
            record.name(),
            record.ticker(),
            record.exchCode()));
  }

  private static List<MappingOutcome> errors(int size) {
    List<MappingOutcome> outcomes = new ArrayList<>(size);
    for (int i = 0; i < size; i++) {
      outcomes.add(MappingOutcome.error());
    }
    return outcomes;
  }

  private void pause() {
    if (delayBetweenBatchesMs <= 0) {
      return;
    }
    try {
      Thread.sleep(delayBetweenBatchesMs);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public Optional<InstrumentIdentity> resolveByTicker(String ticker, String exchCode) {
    if (ticker == null || ticker.isBlank()) {
      return Optional.empty();
    }
    String normalizedTicker = ticker.trim().toUpperCase(Locale.ROOT);
    String normalizedExch =
        (exchCode == null || exchCode.isBlank()) ? null : exchCode.trim().toUpperCase(Locale.ROOT);
    MappingJob query = new MappingJob("TICKER", normalizedTicker, normalizedExch);

    try {
      WebClient.RequestBodySpec spec =
          webClient.post().uri("/v3/mapping").contentType(MediaType.APPLICATION_JSON);
      if (apiKey != null && !apiKey.isBlank()) {
        spec = spec.header("X-OPENFIGI-APIKEY", apiKey);
      }
      List<MappingResult> results =
          spec.bodyValue(List.of(query))
              .retrieve()
              .bodyToMono(new ParameterizedTypeReference<List<MappingResult>>() {})
              .timeout(REQUEST_TIMEOUT)
              .block();
      return toIdentity(results);
    } catch (WebClientResponseException ex) {
      log.warn(
          "OpenFIGI mapping fallo para {} (exch={}): HTTP {}",
          normalizedTicker,
          normalizedExch,
          ex.getStatusCode());
      return Optional.empty();
    } catch (RuntimeException ex) {
      log.warn(
          "OpenFIGI mapping fallo para {} (exch={}): {}",
          normalizedTicker,
          normalizedExch,
          ex.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private Optional<InstrumentIdentity> toIdentity(List<MappingResult> results) {
    if (results == null || results.isEmpty()) {
      return Optional.empty();
    }
    MappingResult first = results.get(0);
    if (first == null || first.data() == null || first.data().isEmpty()) {
      return Optional.empty();
    }
    FigiRecord record = first.data().get(0);
    if (record == null || (isBlank(record.shareClassFigi()) && isBlank(record.compositeFigi()))) {
      return Optional.empty();
    }
    return Optional.of(
        new InstrumentIdentity(
            record.compositeFigi(),
            record.shareClassFigi(),
            record.securityType(),
            record.marketSector(),
            record.name()));
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private record MappingJob(String idType, String idValue, String exchCode) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record MappingResult(List<FigiRecord> data, String warning, String error) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record FigiRecord(
      String figi,
      String name,
      String ticker,
      String exchCode,
      @JsonProperty("compositeFIGI") String compositeFigi,
      @JsonProperty("shareClassFIGI") String shareClassFigi,
      String securityType,
      String marketSector) {}
}
