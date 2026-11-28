package com.mx.cryptomonitor.portfolio.infrastructure.outbound.marketdata;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataRateLimitException;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataServerException;
import com.mx.cryptomonitor.portfolio.domain.exception.UnknownAssetSymbolException;

/**
 * Cierres crudos de EODHD {@code GET /api/eod/{ticker}.{US|MX}}: campo {@code close}, no {@code
 * adjusted_close}, que también descuenta dividendos y cambia hacia atrás con cada pago (ADR-0034).
 * Respaldo de Massive en EUA y de DataBursatil en la BMV (ADR-0034 R2). El token nunca se registra.
 */
@Component
@Order(3)
public class EodhdDailyCloseProvider implements DailyCloseProvider {

  private static final Pattern TICKER = Pattern.compile("^[A-Z0-9_\\-]{1,20}$");

  private final WebClient webClient;
  private final String apiToken;

  public EodhdDailyCloseProvider(
      WebClient.Builder webClientBuilder,
      @Value("${eodhd.base-url:https://eodhd.com}") String baseUrl,
      @Value("${eodhd.api-token:}") String apiToken) {
    this.webClient = webClientBuilder.baseUrl(baseUrl.replaceAll("/$", "")).build();
    this.apiToken = apiToken;
  }

  @Override
  public String name() {
    return "EODHD";
  }

  @Override
  public boolean supports(String market) {
    return apiToken != null
        && !apiToken.isBlank()
        && ("US".equals(market) || "MX".equals(market));
  }

  @Override
  public List<DailyClose> fetchDailyCloses(
      String market, String symbol, LocalDate from, LocalDate to) {
    String ticker = symbol.trim().toUpperCase(Locale.ROOT).replace("*", "");
    if (!TICKER.matcher(ticker).matches()) {
      throw new UnknownAssetSymbolException("EODHD: simbolo con formato no soportado");
    }
    String eodSymbol = ticker + ("MX".equals(market) ? ".MX" : ".US");
    List<Map<String, Object>> rows =
        webClient
            .get()
            .uri(
                uriBuilder ->
                    uriBuilder
                        .path("/api/eod/{symbol}")
                        .queryParam("api_token", apiToken)
                        .queryParam("fmt", "json")
                        .queryParam("period", "d")
                        .queryParam("from", from)
                        .queryParam("to", to)
                        .build(eodSymbol))
            .retrieve()
            .onStatus(
                status -> status.value() == 404,
                resp ->
                    resp.bodyToMono(String.class)
                        .defaultIfEmpty("")
                        .map(body -> new UnknownAssetSymbolException("EODHD sin " + eodSymbol)))
            .onStatus(
                status -> status.value() == 429,
                resp ->
                    resp.bodyToMono(String.class)
                        .defaultIfEmpty("EODHD rate limit exceeded")
                        .map(MarketDataRateLimitException::new))
            .onStatus(
                HttpStatusCode::is5xxServerError,
                resp ->
                    resp.bodyToMono(String.class)
                        .defaultIfEmpty("EODHD server error")
                        .map(body -> new MarketDataServerException("EODHD error: " + body)))
            .onStatus(
                HttpStatusCode::isError,
                resp -> MarketDataResponseErrors.recoverable("EODHD", resp))
            .bodyToMono(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
            .timeout(Duration.ofSeconds(15))
            .onErrorMap(
                ex ->
                    !(ex instanceof MarketDataRateLimitException
                        || ex instanceof MarketDataServerException
                        || ex instanceof UnknownAssetSymbolException),
                ex -> new MarketDataServerException("EODHD request failed"))
            .block();
    if (rows == null) {
      return List.of();
    }
    return rows.stream().map(EodhdDailyCloseProvider::toClose).filter(Objects::nonNull).toList();
  }

  private static DailyClose toClose(Map<String, Object> row) {
    if (row == null || row.get("date") == null || row.get("close") == null) {
      return null;
    }
    String raw = String.valueOf(row.get("close")).trim();
    try {
      BigDecimal close = new BigDecimal(raw);
      return close.signum() > 0
          ? new DailyClose(LocalDate.parse(String.valueOf(row.get("date"))), close)
          : null;
    } catch (RuntimeException ex) {
      return null;
    }
  }
}
