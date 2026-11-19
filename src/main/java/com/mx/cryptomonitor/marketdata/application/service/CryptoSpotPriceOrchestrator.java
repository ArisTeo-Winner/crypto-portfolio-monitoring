package com.mx.cryptomonitor.marketdata.application.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoSpotPriceProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownCryptoPricePort;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapAccessException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapInvalidParamException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapServerException;
import com.mx.cryptomonitor.marketdata.domain.exception.CoinMarketCapSymbolNotFoundException;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;
import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

/**
 * Precio actual de cripto con cadena de respaldo (ADR-0036): CoinMarketCap → Kraken → Coinbase →
 * último precio conocido.
 *
 * <p>Solo un "no existe" explícito de CoinMarketCap detiene la cadena: cubre más monedas que los
 * respaldos. Cualquier otra falla (llave, plan, cuota, servidor, red) pasa al siguiente proveedor.
 * Si nadie responde se sirve el último precio conocido con su hora y proveedor originales, y si
 * tampoco hay, el error del primario, para que el endpoint público responda lo mismo que antes.
 */
@Slf4j
public class CryptoSpotPriceOrchestrator implements AssetPricePort {

  public static final String CACHE_NAME = "cryptoPrices";

  private static final Pattern SYMBOL = Pattern.compile("[A-Z0-9]{1,20}");
  private static final String SERVED_METRIC = "marketdata.crypto.served";
  private static final String FALLBACK_METRIC = "marketdata.crypto.fallback";

  private final List<CryptoSpotPriceProvider> providers;
  private final LastKnownCryptoPricePort lastKnown;
  private final CacheManager cacheManager;
  private final MeterRegistry meterRegistry;

  /**
   * @param providers en orden de consulta; el primero es el primario
   * @param lastKnown último precio conocido; {@code null} lo desactiva
   * @param cacheManager caché {@code cryptoPrices} delante de la cadena; {@code null} la desactiva
   */
  public CryptoSpotPriceOrchestrator(
      List<CryptoSpotPriceProvider> providers,
      LastKnownCryptoPricePort lastKnown,
      CacheManager cacheManager,
      MeterRegistry meterRegistry) {
    this.providers = List.copyOf(providers);
    this.lastKnown = lastKnown;
    this.cacheManager = cacheManager;
    this.meterRegistry = meterRegistry;
  }

  @Override
  public Mono<BigDecimal> getCryptoPriceAmount(String symbol) {
    return getCryptoPrice(symbol).map(quote -> quote.price().amount());
  }

  @Override
  public Mono<PriceQuote> getCryptoPrice(String symbol) {
    String key = canonical(symbol);
    if (key == null) {
      return Mono.error(new CoinMarketCapInvalidParamException("Simbolo de cripto invalido"));
    }
    return Mono.defer(
        () -> {
          Optional<PriceQuote> cached = cached(key);
          if (cached.isPresent()) {
            return Mono.just(cached.get());
          }
          return fromProvider(0, key, null)
              .doOnNext(this::remember)
              .onErrorResume(ex -> !stopsChain(ex), ex -> lastKnownOr(key, ex));
        });
  }

  private Mono<PriceQuote> fromProvider(int index, String symbol, Throwable primaryFailure) {
    if (index >= providers.size()) {
      return Mono.error(asPublicError(symbol, primaryFailure));
    }
    CryptoSpotPriceProvider provider = providers.get(index);
    return Mono.defer(() -> provider.latest(symbol))
        .doOnNext(quote -> served(provider.providerName()))
        .onErrorResume(
            ex -> !stopsChain(ex),
            ex -> {
              String reason = reason(ex);
              meterRegistry
                  .counter(FALLBACK_METRIC, "from", provider.providerName(), "reason", reason)
                  .increment();
              log.warn(
                  "Proveedor {} sin precio de {} ({}): se intenta el siguiente. {}",
                  provider.providerName(),
                  symbol,
                  reason,
                  ex.getMessage());
              return fromProvider(index + 1, symbol, primaryFailure != null ? primaryFailure : ex);
            })
        .switchIfEmpty(
            Mono.defer(
                () -> {
                  meterRegistry
                      .counter(
                          FALLBACK_METRIC, "from", provider.providerName(), "reason", "not_found")
                      .increment();
                  return fromProvider(index + 1, symbol, primaryFailure);
                }));
  }

  private Mono<PriceQuote> lastKnownOr(String symbol, Throwable failure) {
    if (lastKnown == null) {
      return Mono.error(failure);
    }
    return Mono.fromCallable(() -> lastKnown.find(symbol))
        .flatMap(
            last -> {
              if (last.isEmpty()) {
                return Mono.error(failure);
              }
              log.warn(
                  "Sin precio de proveedores para {}: se sirve el ultimo conocido ({}, {}).",
                  symbol,
                  last.get().provider(),
                  last.get().asOf());
              served("last_known");
              return Mono.just(last.get());
            });
  }

  // El endpoint publico solo traduce las excepciones de CoinMarketCap (400/429/502); un error de
  // red
  // del primario llegaria como 500 sin Problem Detail.
  private static Throwable asPublicError(String symbol, Throwable primaryFailure) {
    if (primaryFailure instanceof CoinMarketCapException) {
      return primaryFailure;
    }
    String message = "Ningun proveedor devolvio precio de " + symbol;
    return primaryFailure == null
        ? new CoinMarketCapServerException(message)
        : new CoinMarketCapServerException(message, primaryFailure);
  }

  private static boolean stopsChain(Throwable ex) {
    return ex instanceof CoinMarketCapSymbolNotFoundException;
  }

  private static String reason(Throwable ex) {
    if (ex instanceof CoinMarketCapAccessException) {
      return "access";
    }
    if (ex instanceof CoinMarketCapRateLimitException
        || ex instanceof ExternalProviderRateLimitException) {
      return "rate_limit";
    }
    if (ex instanceof java.util.concurrent.TimeoutException) {
      return "timeout";
    }
    return "error";
  }

  private static String canonical(String symbol) {
    if (symbol == null) {
      return null;
    }
    String key = symbol.trim().toUpperCase(Locale.ROOT);
    return SYMBOL.matcher(key).matches() ? key : null;
  }

  private Optional<PriceQuote> cached(String symbol) {
    try {
      Cache cache = cacheManager == null ? null : cacheManager.getCache(CACHE_NAME);
      return cache == null
          ? Optional.empty()
          : Optional.ofNullable(cache.get(symbol, PriceQuote.class));
    } catch (RuntimeException ex) {
      log.warn("No se pudo leer la cache de precio cripto de {}: {}", symbol, ex.toString());
      return Optional.empty();
    }
  }

  private void remember(PriceQuote quote) {
    try {
      Cache cache = cacheManager == null ? null : cacheManager.getCache(CACHE_NAME);
      if (cache != null) {
        cache.put(quote.symbol(), quote);
      }
    } catch (RuntimeException ex) {
      log.warn(
          "No se pudo guardar en cache el precio cripto de {}: {}", quote.symbol(), ex.toString());
    }
    if (lastKnown != null) {
      lastKnown.save(quote);
    }
  }

  private void served(String source) {
    meterRegistry.counter(SERVED_METRIC, "source", source).increment();
  }
}
