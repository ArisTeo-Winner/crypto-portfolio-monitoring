package com.mx.cryptomonitor.marketdata.infrastructure.outbound.massive;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderUpstreamException;

import reactor.core.Exceptions;
import reactor.core.publisher.Mono;

/**
 * Referencia de tickers de Massive (ADR-0040 F1), solo listados de EE. UU.
 *
 * <ol>
 *   <li>{@code GET /v3/reference/tickers/{ticker}}: 200 con {@code active=true} = vigente; 404 = no
 *       hay listado vigente con ese ticker.
 *   <li>Sin listado vigente, {@code GET /v3/reference/tickers?ticker=X&active=false}: un registro
 *       inactivo = dado de baja, con {@code delisted_utc}; ninguno = Massive no lo conoce.
 * </ol>
 *
 * <p>Verificado en vivo con SYNT (Syntel): 404 en el primero y {@code active=false,
 * delisted_utc=2018-10-10T04:00:00Z} en el segundo. La llave viaja como query param; la URL nunca
 * se registra en logs.
 */
public class MassiveTickerReferenceAdapter implements TickerReferencePort {

  static final String PROVIDER = "massive";
  // delisted_utc marca la medianoche de Nueva York (04:00Z o 05:00Z): la fecha se lee en esa zona.
  private static final ZoneId US_MARKET_ZONE = ZoneId.of("America/New_York");
  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};

  private final WebClient webClient;
  private final String baseUrl;
  private final String apiKey;

  public MassiveTickerReferenceAdapter(WebClient webClient, String baseUrl, String apiKey) {
    this.webClient = webClient;
    this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
    this.apiKey = apiKey;
  }

  @Override
  public ListingLookup lookup(String symbol) {
    String ticker = symbol.trim().toUpperCase(Locale.ROOT);
    Optional<Map<String, Object>> current = fetch(baseUrl + "/v3/reference/tickers/" + ticker);
    if (current.isPresent()) {
      Map<String, Object> result = asMap(current.get().get("results"));
      if (result == null || !Boolean.FALSE.equals(result.get("active"))) {
        return ListingLookup.active();
      }
      return ListingLookup.delisted(delistedOn(result));
    }

    Optional<Map<String, Object>> inactive =
        fetch(baseUrl + "/v3/reference/tickers?ticker=" + ticker + "&active=false&limit=1");
    List<?> results =
        inactive
            .map(body -> body.get("results"))
            .filter(List.class::isInstance)
            .map(List.class::cast)
            .orElse(List.of());
    if (results.isEmpty()) {
      return ListingLookup.notFound();
    }
    return ListingLookup.delisted(delistedOn(asMap(results.get(0))));
  }

  /** Cuerpo de un 200; vacío en un 404. 429 y otros errores se propagan como excepción. */
  private Optional<Map<String, Object>> fetch(String url) {
    String withKey = url + (url.contains("?") ? "&" : "?") + "apiKey=" + apiKey;
    try {
      return webClient
          .get()
          .uri(withKey)
          .exchangeToMono(
              response -> {
                HttpStatusCode status = response.statusCode();
                if (status.is2xxSuccessful()) {
                  return response.bodyToMono(JSON).map(Optional::of);
                }
                if (status.value() == 404) {
                  return response.releaseBody().thenReturn(Optional.<Map<String, Object>>empty());
                }
                if (status.value() == 429) {
                  return response
                      .releaseBody()
                      .then(
                          Mono.error(
                              new ExternalProviderRateLimitException(
                                  PROVIDER, "Massive reference alcanzo su limite de peticiones")));
                }
                return response
                    .releaseBody()
                    .then(
                        Mono.error(
                            new ExternalProviderUpstreamException(
                                PROVIDER, "Massive reference respondio HTTP " + status.value())));
              })
          .timeout(TIMEOUT)
          .blockOptional()
          .flatMap(body -> body);
    } catch (ExternalProviderRateLimitException | ExternalProviderUpstreamException ex) {
      throw ex;
    } catch (RuntimeException ex) {
      Throwable cause = Exceptions.unwrap(ex);
      if (cause instanceof ExternalProviderRateLimitException rateLimit) {
        throw rateLimit;
      }
      if (cause instanceof ExternalProviderUpstreamException upstream) {
        throw upstream;
      }
      throw new ExternalProviderUpstreamException(
          PROVIDER, "No se pudo consultar la referencia de tickers de Massive", cause);
    }
  }

  private static LocalDate delistedOn(Map<String, Object> result) {
    if (result == null) {
      return null;
    }
    Object raw = result.get("delisted_utc");
    if (raw == null) {
      return null;
    }
    try {
      return OffsetDateTime.parse(String.valueOf(raw))
          .atZoneSameInstant(US_MARKET_ZONE)
          .toLocalDate();
    } catch (DateTimeParseException ex) {
      return null;
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object value) {
    return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
  }
}
