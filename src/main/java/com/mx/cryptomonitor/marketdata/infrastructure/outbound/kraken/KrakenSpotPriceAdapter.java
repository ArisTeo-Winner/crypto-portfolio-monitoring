package com.mx.cryptomonitor.marketdata.infrastructure.outbound.kraken;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.CryptoSpotPriceProvider;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderUpstreamException;
import com.mx.cryptomonitor.marketdata.domain.model.AssetType;
import com.mx.cryptomonitor.marketdata.domain.model.Money;
import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.ProviderId;

import reactor.core.publisher.Mono;

/**
 * Respaldo secundario del precio actual de cripto (ADR-0036): Kraken {@code GET
 * /0/public/Ticker?pair={SYM}USD&assetVersion=1}, público y sin llave. Con {@code assetVersion=1}
 * Kraken acepta el símbolo canónico y responde la llave en forma display ({@code BTC/USD},
 * ADR-0022); se toma la única entrada de {@code result} y su último precio negociado ({@code
 * c[0]}).
 *
 * <p>Kraken responde HTTP 200 también en error, con el detalle en {@code error}: {@code
 * EQuery:Unknown asset pair} es "no conozco el símbolo" (vacío); cualquier otro, una falla.
 */
public class KrakenSpotPriceAdapter implements CryptoSpotPriceProvider {

  private static final String PROVIDER = "kraken";

  private final WebClient webClient;
  private final String baseUrl;
  private final Duration timeout;
  private final Clock clock;

  public KrakenSpotPriceAdapter(
      WebClient webClient, String baseUrl, Duration timeout, Clock clock) {
    this.webClient = webClient;
    this.baseUrl = baseUrl;
    this.timeout = timeout;
    this.clock = clock;
  }

  @Override
  public String providerName() {
    return PROVIDER;
  }

  @Override
  public Mono<PriceQuote> latest(String symbol) {
    return webClient
        .get()
        .uri(baseUrl + "/0/public/Ticker?pair={pair}&assetVersion=1", symbol + "USD")
        .exchangeToMono(
            response -> {
              int status = response.statusCode().value();
              if (response.statusCode().is2xxSuccessful()) {
                return response.bodyToMono(Map.class).flatMap(body -> toQuote(symbol, body));
              }
              if (status == 429) {
                return response
                    .releaseBody()
                    .then(
                        Mono.error(
                            new ExternalProviderRateLimitException(
                                PROVIDER, "Kraken alcanzo su limite de peticiones")));
              }
              return response
                  .releaseBody()
                  .then(
                      Mono.error(
                          new ExternalProviderUpstreamException(
                              PROVIDER, "Kraken respondio HTTP " + status)));
            })
        .timeout(timeout);
  }

  private Mono<PriceQuote> toQuote(String symbol, Map<?, ?> body) {
    if (body.get("error") instanceof List<?> errors && !errors.isEmpty()) {
      String joined = String.join(",", errors.stream().map(String::valueOf).toList());
      String lower = joined.toLowerCase(Locale.ROOT);
      if (lower.contains("unknown asset")) {
        return Mono.empty();
      }
      if (lower.contains("too many requests") || lower.contains("rate limit")) {
        return Mono.error(new ExternalProviderRateLimitException(PROVIDER, "Kraken: " + joined));
      }
      return Mono.error(new ExternalProviderUpstreamException(PROVIDER, "Kraken: " + joined));
    }
    if (!(body.get("result") instanceof Map<?, ?> result) || result.size() != 1) {
      return Mono.error(
          new ExternalProviderUpstreamException(PROVIDER, "Kraken: resultado inesperado"));
    }
    if (!(result.values().iterator().next() instanceof Map<?, ?> ticker)
        || !(ticker.get("c") instanceof List<?> lastTrade)
        || lastTrade.isEmpty()) {
      return Mono.error(
          new ExternalProviderUpstreamException(PROVIDER, "Kraken: ticker sin ultimo precio"));
    }
    BigDecimal price = new BigDecimal(String.valueOf(lastTrade.get(0)).trim());
    return Mono.just(
        new PriceQuote(
            symbol, AssetType.CRYPTO, new Money(price, "USD"), clock.instant(), ProviderId.KRAKEN));
  }
}
