package com.mx.cryptomonitor.portfolio.infrastructure.outbound.marketdata;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataRateLimitException;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataServerException;

/**
 * Cierres crudos de Massive ({@code adjusted=false}), primero en EUA (ADR-0034 R2): más historia
 * que EODHD gratuito y sin tope diario. La key viaja como query param y nunca se registra la URL.
 */
@Component
@ConditionalOnExpression(
    "'${marketdata.massive.base-url:}' != '' and '${marketdata.massive.api-key:}' != ''")
@Order(2)
public class MassiveDailyCloseProvider implements DailyCloseProvider {

  // Una barra diaria de Massive empieza a la medianoche de Nueva York.
  private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

  private final WebClient webClient;
  private final String baseUrl;
  private final String apiKey;

  public MassiveDailyCloseProvider(
      WebClient.Builder webClientBuilder,
      @Value("${marketdata.massive.base-url}") String baseUrl,
      @Value("${marketdata.massive.api-key}") String apiKey) {
    this.webClient = webClientBuilder.build();
    this.baseUrl = baseUrl.replaceAll("/$", "");
    this.apiKey = apiKey;
  }

  @Override
  public String name() {
    return "MASSIVE";
  }

  @Override
  public boolean supports(String market) {
    return "US".equals(market);
  }

  @Override
  public List<DailyClose> fetchDailyCloses(
      String market, String symbol, LocalDate from, LocalDate to) {
    Map<?, ?> json =
        webClient
            .get()
            .uri(
                UriComponentsBuilder.fromUriString(baseUrl)
                    .path("/v2/aggs/ticker/{ticker}/range/1/day/{from}/{to}")
                    .queryParam("adjusted", "false")
                    .queryParam("sort", "asc")
                    .queryParam("limit", 50000)
                    .queryParam("apiKey", "{apiKey}")
                    .encode()
                    .buildAndExpand(symbol.trim().toUpperCase(Locale.ROOT), from, to, apiKey)
                    .toUri())
            .retrieve()
            .onStatus(
                status -> status.value() == 429,
                resp ->
                    resp.bodyToMono(String.class)
                        .defaultIfEmpty("Massive rate limit exceeded")
                        .map(MarketDataRateLimitException::new))
            .onStatus(
                HttpStatusCode::is5xxServerError,
                resp ->
                    resp.bodyToMono(String.class)
                        .defaultIfEmpty("Massive server error")
                        .map(body -> new MarketDataServerException("Massive error: " + body)))
            .onStatus(
                HttpStatusCode::isError,
                resp -> MarketDataResponseErrors.recoverable("Massive", resp))
            .bodyToMono(Map.class)
            .block();
    if (json == null || !(json.get("results") instanceof List<?> results)) {
      return List.of();
    }
    return results.stream()
        .filter(Map.class::isInstance)
        .map(Map.class::cast)
        .map(MassiveDailyCloseProvider::toClose)
        .filter(Objects::nonNull)
        .toList();
  }

  private static DailyClose toClose(Map<?, ?> bar) {
    Object timestamp = bar.get("t");
    Object close = bar.get("c");
    if (timestamp == null || close == null) {
      return null;
    }
    LocalDate date =
        Instant.ofEpochMilli(Long.parseLong(String.valueOf(timestamp)))
            .atZone(NEW_YORK)
            .toLocalDate();
    BigDecimal price = new BigDecimal(String.valueOf(close));
    return price.signum() > 0 ? new DailyClose(date, price) : null;
  }
}
