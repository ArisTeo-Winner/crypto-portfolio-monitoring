package com.mx.cryptomonitor.portfolio.infrastructure.outbound.marketdata;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataRateLimitException;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataServerException;
import com.mx.cryptomonitor.portfolio.domain.exception.UnknownAssetSymbolException;

/**
 * Cierres crudos de AlphaVantage {@code TIME_SERIES_DAILY} ({@code 4. close}) para EUA. Último en
 * EUA: el plan gratuito da 25 llamadas al día.
 */
@Component
@Order(4)
public class AlphaVantageDailyCloseProvider implements DailyCloseProvider {

  private static final String SERIES_KEY = "Time Series (Daily)";
  // compact trae las últimas 100 sesiones (unos 140 días naturales).
  private static final int COMPACT_DAYS = 140;

  private final WebClient webClient;
  private final String baseUrl;
  private final String apiKey;

  public AlphaVantageDailyCloseProvider(
      WebClient.Builder webClientBuilder,
      @Value("${marketdata.alphavantage.base-url}") String baseUrl,
      @Value("${marketdata.alphavantage.api-key}") String apiKey) {
    this.webClient = webClientBuilder.build();
    this.baseUrl = baseUrl.replaceAll("/$", "");
    this.apiKey = apiKey;
  }

  @Override
  public String name() {
    return "ALPHAVANTAGE";
  }

  @Override
  public boolean supports(String market) {
    return "US".equals(market) && apiKey != null && !apiKey.isBlank();
  }

  @Override
  public List<DailyClose> fetchDailyCloses(
      String market, String symbol, LocalDate from, LocalDate to) {
    boolean compact = !from.isBefore(LocalDate.now(ZoneOffset.UTC).minusDays(COMPACT_DAYS));
    Map<?, ?> json =
        webClient
            .get()
            .uri(
                UriComponentsBuilder.fromUriString(baseUrl)
                    .path("/query")
                    .queryParam("function", "TIME_SERIES_DAILY")
                    .queryParam("symbol", "{symbol}")
                    .queryParam("outputsize", compact ? "compact" : "full")
                    .queryParam("apikey", "{apiKey}")
                    .encode()
                    .buildAndExpand(symbol.trim().toUpperCase(Locale.ROOT), apiKey)
                    .toUri())
            .retrieve()
            .onStatus(
                status -> status.value() == 429,
                resp ->
                    resp.bodyToMono(String.class)
                        .defaultIfEmpty("AlphaVantage rate limit exceeded")
                        .map(MarketDataRateLimitException::new))
            .onStatus(
                HttpStatusCode::is5xxServerError,
                resp ->
                    resp.bodyToMono(String.class)
                        .defaultIfEmpty("AlphaVantage server error")
                        .map(body -> new MarketDataServerException("AlphaVantage error: " + body)))
            .onStatus(
                HttpStatusCode::isError,
                resp -> MarketDataResponseErrors.recoverable("AlphaVantage", resp))
            .bodyToMono(Map.class)
            .block();
    if (json == null) {
      return List.of();
    }
    if (json.containsKey("Note")) {
      throw new MarketDataRateLimitException(String.valueOf(json.get("Note")));
    }
    if (json.containsKey("Information")) {
      throw new MarketDataServerException(String.valueOf(json.get("Information")));
    }
    if (json.containsKey("Error Message")) {
      throw new UnknownAssetSymbolException(String.valueOf(json.get("Error Message")));
    }
    if (!(json.get(SERIES_KEY) instanceof Map<?, ?> series)) {
      return List.of();
    }
    return series.entrySet().stream()
        .filter(e -> e.getKey() != null && e.getValue() instanceof Map<?, ?>)
        .map(e -> toClose(String.valueOf(e.getKey()), (Map<?, ?>) e.getValue()))
        .filter(c -> c != null && !c.date().isBefore(from) && !c.date().isAfter(to))
        .sorted(Comparator.comparing(DailyClose::date))
        .toList();
  }

  private static DailyClose toClose(String date, Map<?, ?> values) {
    Object close = values.get("4. close");
    if (close == null) {
      return null;
    }
    BigDecimal price = new BigDecimal(String.valueOf(close));
    return price.signum() > 0 ? new DailyClose(LocalDate.parse(date), price) : null;
  }
}
