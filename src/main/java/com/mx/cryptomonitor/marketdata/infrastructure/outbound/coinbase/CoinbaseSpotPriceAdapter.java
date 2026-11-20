package com.mx.cryptomonitor.marketdata.infrastructure.outbound.coinbase;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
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
 * Último respaldo del precio actual de cripto (ADR-0036): Coinbase {@code GET
 * /v2/prices/{SYM}-USD/spot}, público y sin llave (distinto de la API CDP con JWT de las velas,
 * ADR-0023). Responde {@code {"data":{"amount":"62733.645","base":"BTC","currency":"USD"}}}; un
 * símbolo que Coinbase no lista da HTTP 404, que aquí significa "no lo conozco" (vacío).
 */
public class CoinbaseSpotPriceAdapter implements CryptoSpotPriceProvider {

  private static final String PROVIDER = "coinbase";

  private final WebClient webClient;
  private final String baseUrl;
  private final Duration timeout;
  private final Clock clock;

  public CoinbaseSpotPriceAdapter(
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
        .uri(baseUrl + "/v2/prices/{pair}/spot", symbol + "-USD")
        .exchangeToMono(
            response -> {
              int status = response.statusCode().value();
              if (response.statusCode().is2xxSuccessful()) {
                return response.bodyToMono(Map.class).flatMap(body -> toQuote(symbol, body));
              }
              if (status == 404) {
                return response.releaseBody().then(Mono.<PriceQuote>empty());
              }
              if (status == 429) {
                return response
                    .releaseBody()
                    .then(
                        Mono.error(
                            new ExternalProviderRateLimitException(
                                PROVIDER, "Coinbase alcanzo su limite de peticiones")));
              }
              return response
                  .releaseBody()
                  .then(
                      Mono.error(
                          new ExternalProviderUpstreamException(
                              PROVIDER, "Coinbase respondio HTTP " + status)));
            })
        .timeout(timeout);
  }

  private Mono<PriceQuote> toQuote(String symbol, Map<?, ?> body) {
    if (!(body.get("data") instanceof Map<?, ?> data)
        || data.get("amount") == null
        || !"USD".equals(data.get("currency"))) {
      return Mono.error(
          new ExternalProviderUpstreamException(PROVIDER, "Coinbase: respuesta sin precio en USD"));
    }
    BigDecimal price = new BigDecimal(String.valueOf(data.get("amount")).trim());
    return Mono.just(
        new PriceQuote(
            symbol,
            AssetType.CRYPTO,
            new Money(price, "USD"),
            clock.instant(),
            ProviderId.COINBASE));
  }
}
