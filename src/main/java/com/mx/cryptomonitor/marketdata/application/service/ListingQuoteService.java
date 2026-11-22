package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.mx.cryptomonitor.marketdata.application.port.out.LastKnownQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.LocalTickerPort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.domain.model.QuoteCurrencyScale;
import com.mx.cryptomonitor.marketdata.domain.model.StockQuote;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Ruteo de precio por bolsa (ADR-0040 F3).
 *
 * <ul>
 *   <li>Bolsas de EUA o sin bolsa: la cadena de siempre por ticker ({@link
 *       StockQuoteOrchestrator}), sin ningún cambio de comportamiento.
 *   <li>Otra bolsa sin proveedor configurado o desconocida: sin cotización. Antes caía a la cadena
 *       de EUA con etiqueta USD, el precio de otro valor.
 *   <li>Bolsas configuradas en {@code marketdata.listing.routed-mics} (Londres por defecto): su
 *       propia cadena, con el formato de cada proveedor y el precio en moneda de liquidación.
 *   <li>Bolsas en {@code marketdata.listing.quote-only-mics}: la misma cadena propia, pero solo
 *       para quien pide el precio con la bolsa; {@link #routes} responde false para ellas. Desde
 *       ADR-0032 la BMV ya no está aquí: se rutea y las posiciones en pesos usan su precio.
 * </ul>
 *
 * <p>En la cadena por bolsa, el ticker se traduce al de esa bolsa cuando la identidad de listados
 * lo conoce distinto: {@code MELI} con {@code XMEX} se cotiza como {@code MELIN}, que es lo que
 * conoce DataBursatil (comprobante GBM "MELI N"). Así el ticker de EUA y el de la BMV dan el mismo
 * precio y comparten el mismo registro.
 *
 * <p>En la cadena por bolsa, el último precio se guarda con llave {@code {MIC}:{TICKER}} (ADR-0040
 * 4b), así SYNT de Londres nunca se mezcla con SYNT de EUA. Ese mismo registro hace de caché: si se
 * obtuvo hace menos de {@code freshFor}, no se consulta a nadie; los proveedores gratuitos de
 * Londres dan 20–25 consultas al día. Ante un fallo total se sirve el último conocido. La memoria
 * de símbolos desconocidos y la detección de bajas siguen siendo solo de EUA.
 */
@Slf4j
public class ListingQuoteService implements ListingQuotePort {

  // El asterisco final es la serie única de la BMV (WALMEX*).
  private static final Pattern TICKER = Pattern.compile("^[A-Z0-9][A-Z0-9.\\-]{0,19}\\*?$");
  private static final Pattern MIC = Pattern.compile("^[A-Z0-9]{4}$");
  private static final String US_CHAIN = "us-chain";
  static final String SERVED_METRIC = "marketdata.listing.quote.served";

  private final List<ListingQuoteProvider> providers;
  private final MarketDataProvider usChain;
  private final LastKnownQuotePort quoteStore;
  private final Set<String> routedMics;
  private final Set<String> quoteOnlyMics;
  private final Duration freshFor;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final LocalTickerPort localTickers;

  /**
   * @param quoteStore último precio conocido; null desactiva la caché y el respaldo
   */
  public ListingQuoteService(
      List<ListingQuoteProvider> providers,
      MarketDataProvider usChain,
      LastKnownQuotePort quoteStore,
      Set<String> routedMics,
      Duration freshFor,
      MeterRegistry meterRegistry,
      Clock clock) {
    this(providers, usChain, quoteStore, routedMics, Set.of(), freshFor, meterRegistry, clock);
  }

  public ListingQuoteService(
      List<ListingQuoteProvider> providers,
      MarketDataProvider usChain,
      LastKnownQuotePort quoteStore,
      Set<String> routedMics,
      Set<String> quoteOnlyMics,
      Duration freshFor,
      MeterRegistry meterRegistry,
      Clock clock) {
    this(
        providers,
        usChain,
        quoteStore,
        routedMics,
        quoteOnlyMics,
        freshFor,
        meterRegistry,
        clock,
        LocalTickerPort.NONE);
  }

  /**
   * @param quoteOnlyMics bolsas con cadena propia que no cambian la valuación ({@link #routes})
   * @param localTickers ticker en la bolsa cuando difiere del nuestro (MELI → MELIN)
   */
  public ListingQuoteService(
      List<ListingQuoteProvider> providers,
      MarketDataProvider usChain,
      LastKnownQuotePort quoteStore,
      Set<String> routedMics,
      Set<String> quoteOnlyMics,
      Duration freshFor,
      MeterRegistry meterRegistry,
      Clock clock,
      LocalTickerPort localTickers) {
    this.providers = List.copyOf(providers);
    this.usChain = usChain;
    this.quoteStore = quoteStore;
    this.routedMics = normalizeMics(routedMics);
    this.quoteOnlyMics = normalizeMics(quoteOnlyMics);
    this.freshFor = freshFor;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.localTickers = localTickers;
  }

  @Override
  public boolean routes(String mic) {
    return mic != null && routedMics.contains(mic.trim().toUpperCase(Locale.ROOT));
  }

  @Override
  public Optional<ListingQuote> latest(ListingRef listing) {
    String ticker = canonical(listing.ticker());
    if (ticker == null || !TICKER.matcher(ticker).matches()) {
      return Optional.empty();
    }
    String mic = canonical(listing.mic());
    if (mic == null || isUsMic(mic)) {
      return usChain
          .getLatest(ticker)
          .map(price -> new ListingQuote(price, "USD", clock.instant(), US_CHAIN));
    }
    if (!MIC.matcher(mic).matches()) {
      return Optional.empty();
    }
    if (!hasOwnChain(mic)) {
      // La cadena de EUA cotiza en dólares el ticker de EUA. Servirla para otra bolsa daría el
      // precio de otro valor, o uno en dólares etiquetado como de esa bolsa.
      log.debug(
          "{} no tiene proveedor de precio configurado; {} queda sin cotizacion.", mic, ticker);
      return Optional.empty();
    }
    String quoteCurrency = quoteCurrencyOf(mic, listing.quoteCurrency());
    return routed(new ListingRef(exchangeTicker(ticker, mic), mic, quoteCurrency));
  }

  private String exchangeTicker(String ticker, String mic) {
    Optional<String> local =
        ListingMarkets.compositeCodeOfMic(mic)
            .flatMap(code -> localTickers.localTicker(ticker, code))
            .map(ListingQuoteService::canonical)
            .filter(t -> TICKER.matcher(t).matches());
    local.ifPresent(t -> log.debug("{} se cotiza en {} como {}", ticker, mic, t));
    return local.orElse(ticker);
  }

  private Optional<ListingQuote> routed(ListingRef listing) {
    String key = listing.mic() + ":" + listing.ticker();
    String currency = QuoteCurrencyScale.settlementCurrency(listing.quoteCurrency());

    Optional<StockQuote> last = findLast(key);
    if (last.isPresent() && isFresh(last.get())) {
      served("cached");
      return last.map(q -> toQuote(q, currency));
    }

    for (ListingQuoteProvider provider : providers) {
      if (!provider.supports(listing.mic())) {
        continue;
      }
      try {
        Optional<ListingQuote> quote = provider.latest(listing);
        if (quote.isPresent()) {
          save(key, quote.get());
          served("provider");
          return quote;
        }
      } catch (ExternalProviderInvalidSymbolException ex) {
        // Cada proveedor escribe la bolsa a su manera; que uno no conozca el formato no dice que
        // el listado no exista. Se sigue con el siguiente y no se marca nada.
        log.info(
            "Proveedor {} no reconoce el listado {}; se prueba el siguiente.",
            provider.providerName(),
            key);
      } catch (RuntimeException ex) {
        log.warn(
            "Proveedor {} fallo al cotizar el listado {}: {}",
            provider.providerName(),
            key,
            ex.getClass().getSimpleName());
      }
    }

    if (last.isPresent()) {
      log.warn(
          "Sin precio de proveedores para el listado {}: se sirve el ultimo conocido ({}, {}).",
          key,
          last.get().provider(),
          last.get().fetchedAt());
      served("last_known_fallback");
      return last.map(q -> toQuote(q, currency));
    }
    served("none");
    return Optional.empty();
  }

  private Optional<StockQuote> findLast(String key) {
    if (quoteStore == null) {
      return Optional.empty();
    }
    return quoteStore.findLast(key);
  }

  private void save(String key, ListingQuote quote) {
    if (quoteStore == null) {
      return;
    }
    quoteStore.saveLast(
        key, new StockQuote(quote.price(), quote.fetchedAt(), quote.provider(), null));
  }

  private boolean isFresh(StockQuote quote) {
    Instant fetchedAt = quote.fetchedAt();
    return fetchedAt != null && !fetchedAt.plus(freshFor).isBefore(clock.instant());
  }

  private static ListingQuote toQuote(StockQuote quote, String currency) {
    return new ListingQuote(quote.price(), currency, quote.fetchedAt(), quote.provider());
  }

  private void served(String source) {
    meterRegistry.counter(SERVED_METRIC, "source", source).increment();
  }

  private boolean hasOwnChain(String mic) {
    return routes(mic) || quoteOnlyMics.contains(mic);
  }

  private boolean isUsMic(String mic) {
    return !hasOwnChain(mic)
        && ListingMarkets.compositeCodeOfMic(mic).filter(ListingMarkets.US::equals).isPresent();
  }

  private static String quoteCurrencyOf(String mic, String quoteCurrency) {
    if (quoteCurrency != null && !quoteCurrency.isBlank()) {
      return quoteCurrency.trim();
    }
    return ListingMarkets.compositeCodeOfMic(mic)
        .flatMap(code -> ListingMarkets.quoteCurrency(code, null))
        .orElse(null);
  }

  private static Set<String> normalizeMics(Set<String> mics) {
    return mics.stream()
        .map(m -> m.trim().toUpperCase(Locale.ROOT))
        .filter(m -> !m.isEmpty())
        .collect(Collectors.toUnmodifiableSet());
  }

  private static String canonical(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return value.trim().toUpperCase(Locale.ROOT);
  }
}
