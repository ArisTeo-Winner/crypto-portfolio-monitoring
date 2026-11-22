package com.mx.cryptomonitor.marketdata.application.service;

import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

import com.mx.cryptomonitor.asset.application.port.in.SecurityStatusPort;
import com.mx.cryptomonitor.marketdata.application.port.out.DelistedSymbolPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort.ListingLookup;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort.ListingState;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Detecta bajas en bolsa (ADR-0040 F1). La cadena de cotización avisa ({@link #suspect}) cuando un
 * símbolo no obtuvo precio; fuera del hilo de la petición se pregunta a la referencia de tickers y,
 * si el ticker ya no tiene listado vigente, se deja de cotizar y se marca el catálogo.
 *
 * <p>Cada símbolo se verifica a lo más una vez por intervalo y hay un tope diario (ver {@link
 * DelistedSymbolPort#claimCheck}): el endpoint de cotización es público y la referencia tiene
 * límite de peticiones.
 */
@Slf4j
public class DelistingDetector {

  // Misma forma de ticker que la memoria de símbolos desconocidos (ADR-0035).
  private static final Pattern TICKER = Pattern.compile("[A-Z0-9^][A-Z0-9.=-]{0,19}");
  private static final String METRIC = "marketdata.quote.delisting.checks";

  private final TickerReferencePort reference;
  private final DelistedSymbolPort store;
  private final SecurityStatusPort catalog;
  private final Executor executor;
  private final MeterRegistry meterRegistry;

  public DelistingDetector(
      TickerReferencePort reference,
      DelistedSymbolPort store,
      SecurityStatusPort catalog,
      Executor executor,
      MeterRegistry meterRegistry) {
    this.reference = reference;
    this.store = store;
    this.catalog = catalog;
    this.executor = executor;
    this.meterRegistry = meterRegistry;
  }

  public boolean isDelisted(String symbol) {
    String key = canonical(symbol);
    return key != null && store.isDelisted(key);
  }

  /** Pide verificar un símbolo sin precio. No bloquea: la verificación corre en otro hilo. */
  public void suspect(String symbol) {
    String key = canonical(symbol);
    if (key == null) {
      return;
    }
    try {
      executor.execute(() -> check(key));
    } catch (RejectedExecutionException ex) {
      // Cola llena: se descarta; el siguiente fallo de cotización lo vuelve a pedir.
      meterRegistry.counter(METRIC, "result", "rejected").increment();
    }
  }

  void check(String symbol) {
    if (!store.claimCheck(symbol)) {
      return;
    }
    ListingLookup lookup;
    try {
      lookup = reference.lookup(symbol);
    } catch (RuntimeException ex) {
      store.releaseCheck(symbol);
      meterRegistry.counter(METRIC, "result", "error").increment();
      log.warn("No se pudo verificar si {} sigue cotizando: {}", symbol, ex.toString());
      return;
    }
    if (lookup.state() != ListingState.DELISTED) {
      meterRegistry
          .counter(METRIC, "result", lookup.state().name().toLowerCase(Locale.ROOT))
          .increment();
      return;
    }
    store.markDelisted(symbol, lookup.delistedOn());
    try {
      catalog.markDelisted(symbol, lookup.delistedOn());
    } catch (RuntimeException ex) {
      // La cadena ya dejó de cotizarlo; el catálogo se reintenta en la siguiente verificación.
      log.warn("No se pudo marcar {} como dado de baja en el catalogo: {}", symbol, ex.toString());
    }
    meterRegistry.counter(METRIC, "result", "delisted").increment();
    log.info(
        "{} fue dado de baja (fecha segun la referencia de tickers: {}); deja de cotizarse.",
        symbol,
        lookup.delistedOn() == null ? "desconocida" : lookup.delistedOn());
  }

  private static String canonical(String symbol) {
    if (symbol == null) {
      return null;
    }
    String key = symbol.trim().toUpperCase(Locale.ROOT);
    return TICKER.matcher(key).matches() ? key : null;
  }
}
