package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.asset.application.port.in.BmvIssueQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;

import lombok.extern.slf4j.Slf4j;

/**
 * Único lugar que decide de dónde sale el precio actual de una posición (ADR-0035).
 *
 * <p>Bonos y divisas nunca entran a la cadena de cotizaciones de acciones: ningún proveedor de
 * acciones los cotiza y cada intento gasta cuota. Un resultado vacío significa "sin fuente"; cada
 * llamador aplica su propio respaldo (valor previo, último precio de operación).
 *
 * <p>El precio sale con su moneda (ADR-0032 D4): un listado de la BMV cotiza en pesos con el precio
 * de la BMV, no con el de EUA convertido. Si la BMV no responde y el valor es del SIC, se usa el
 * precio de EUA de la misma clase de acción por el tipo de cambio de hoy, marcado como derivado.
 */
@Component
@Slf4j
public class CurrentAssetPriceResolver {

  private static final String USD_MXN = "USDMXN";
  private static final String BMV = "XMEX";
  private static final String USD = "USD";
  private static final String MXN = "MXN";

  private final AssetPricePort assetPricePort;
  private final MarketDataProvider marketDataProvider;
  private final FxRatePort fxRatePort;
  private final ListingQuotePort listingQuotes;
  private final BmvIssueQueryPort bmvIssues;
  private final Clock clock;
  private final FixedIncomeSeriesBuilder fixedIncomeSeriesBuilder = new FixedIncomeSeriesBuilder();

  public CurrentAssetPriceResolver(
      AssetPricePort assetPricePort,
      MarketDataProvider marketDataProvider,
      FxRatePort fxRatePort,
      Clock clock) {
    this(assetPricePort, marketDataProvider, fxRatePort, null, null, clock);
  }

  public CurrentAssetPriceResolver(
      AssetPricePort assetPricePort,
      MarketDataProvider marketDataProvider,
      FxRatePort fxRatePort,
      ListingQuotePort listingQuotes,
      Clock clock) {
    this(assetPricePort, marketDataProvider, fxRatePort, listingQuotes, null, clock);
  }

  /**
   * @param listingQuotes ruteo de precio por bolsa (ADR-0040 F3); null = todo por la cadena de EUA
   * @param bmvIssues referencia de EUA de un valor del SIC (ADR-0032 D6); null = sin precio
   *     derivado
   */
  @Autowired
  public CurrentAssetPriceResolver(
      AssetPricePort assetPricePort,
      MarketDataProvider marketDataProvider,
      FxRatePort fxRatePort,
      ListingQuotePort listingQuotes,
      BmvIssueQueryPort bmvIssues,
      Clock clock) {
    this.assetPricePort = assetPricePort;
    this.marketDataProvider = marketDataProvider;
    this.fxRatePort = fxRatePort;
    this.listingQuotes = listingQuotes;
    this.bmvIssues = bmvIssues;
    this.clock = clock;
  }

  /** Procedencia del precio, para que el response diga si es de la bolsa o derivado (D4). */
  public enum PriceSource {
    /** Cadena de EUA o fuente propia del tipo de activo (cripto, devengo, Banxico). */
    MARKET,
    /** La bolsa del listado (BMV). */
    LISTING,
    /** Precio de EUA de la misma clase de acción × tipo de cambio de hoy. */
    DERIVED_FX
  }

  /** Precio unitario en su moneda. */
  public record QuotedPrice(BigDecimal amount, String currency, PriceSource source) {}

  /**
   * Monto del precio en su propia moneda (ver {@link #currentQuote}).
   *
   * @param transactions operaciones de la posición; solo se consultan para valuar un bono, así el
   *     llamador que ya las tiene no paga una segunda lectura y el que no las necesita no la hace
   */
  public Optional<BigDecimal> currentPrice(
      String symbol, String assetType, Supplier<List<PortfolioTransactionSnapshot>> transactions) {
    return currentPrice(symbol, assetType, null, transactions);
  }

  public Optional<BigDecimal> currentPrice(
      String symbol,
      String assetType,
      String mic,
      Supplier<List<PortfolioTransactionSnapshot>> transactions) {
    return currentQuote(symbol, assetType, mic, transactions).map(QuotedPrice::amount);
  }

  /**
   * @param mic bolsa del listado de la posición (ADR-0040 F2); null = se cotiza en EUA por ticker
   */
  public Optional<QuotedPrice> currentQuote(
      String symbol,
      String assetType,
      String mic,
      Supplier<List<PortfolioTransactionSnapshot>> transactions) {
    Optional<AssetType> type = AssetType.fromSafe(assetType);
    if (type.isEmpty()) {
      // Tipo desconocido: se conserva el comportamiento previo; la memoria de símbolos
      // desconocidos de marketdata acota el costo si nadie lo cotiza.
      return usd(marketDataProvider.getLatest(symbol));
    }
    return switch (type.get()) {
      case CRYPTO -> usd(assetPricePort.getCryptoPriceAmount(symbol).blockOptional());
      case STOCK, ETF, INDEX -> equityPrice(symbol, mic);
      case GOVERNMENT_BOND -> accruedBondPrice(symbol, transactions.get());
        // Pesos por dólar: el precio de un dólar, en pesos.
      case FOREX -> forexRate(symbol).map(rate -> new QuotedPrice(rate, MXN, PriceSource.MARKET));
      case CORPORATE_BOND -> Optional.empty();
    };
  }

  public static boolean changesOncePerDay(String assetType) {
    return AssetType.fromSafe(assetType).filter(t -> t == AssetType.GOVERNMENT_BOND).isPresent();
  }

  /**
   * Un listado de una bolsa con ruteo propio no se cotiza con el ticker de EUA: podría ser otra
   * empresa (SYNT de Londres es Synthomer; SYNT de EUA fue Syntel).
   *
   * <ul>
   *   <li>BMV: precio de la BMV en pesos; si no responde, el derivado del SIC.
   *   <li>Londres: su precio sale en libras y todavía no hay tipo de cambio GBP (ADR-0040 F4b), así
   *       que se conserva el valor previo.
   * </ul>
   */
  private Optional<QuotedPrice> equityPrice(String symbol, String mic) {
    if (mic == null || listingQuotes == null || !listingQuotes.routes(mic)) {
      return usd(marketDataProvider.getLatest(symbol));
    }
    Optional<QuotedPrice> listed =
        listingQuotes
            .latest(new ListingRef(symbol, mic, null))
            .filter(q -> q.price() != null && q.price().signum() > 0 && q.currency() != null)
            .map(
                q ->
                    new QuotedPrice(
                        q.price(),
                        q.currency().trim().toUpperCase(Locale.ROOT),
                        PriceSource.LISTING))
            .filter(q -> USD.equals(q.currency()) || MXN.equals(q.currency()));
    if (listed.isPresent()) {
      return listed;
    }
    if (BMV.equalsIgnoreCase(mic.trim())) {
      return derivedFromReference(symbol);
    }
    log.debug(
        "{} cotiza en {}: su precio se valuara al tener el tipo de cambio de su moneda (F4b).",
        symbol,
        mic);
    return Optional.empty();
  }

  private Optional<QuotedPrice> derivedFromReference(String symbol) {
    if (bmvIssues == null) {
      return Optional.empty();
    }
    Optional<String> reference = bmvIssues.referenceTicker(symbol);
    if (reference.isEmpty()) {
      log.debug(
          "{} sin precio de la BMV ni referencia de EUA: se conserva el valor previo.", symbol);
      return Optional.empty();
    }
    Optional<BigDecimal> usPrice = marketDataProvider.getLatest(reference.get());
    if (usPrice.isEmpty()) {
      return Optional.empty();
    }
    Optional<BigDecimal> rate = fxRatePort.usdMxnRate().filter(r -> r.signum() > 0);
    if (rate.isEmpty()) {
      return Optional.empty();
    }
    log.info(
        "{} sin precio de la BMV: se deriva del precio de {} en EUA por el tipo de cambio de hoy.",
        symbol,
        reference.get());
    return Optional.of(
        new QuotedPrice(usPrice.get().multiply(rate.get()), MXN, PriceSource.DERIVED_FX));
  }

  // El devengo sale del nominal de las compras, así que está en la moneda en que se compró.
  private Optional<QuotedPrice> accruedBondPrice(
      String symbol, List<PortfolioTransactionSnapshot> transactions) {
    Optional<BigDecimal> price =
        fixedIncomeSeriesBuilder.accruedPriceAt(transactions, clock.instant());
    if (price.isEmpty()) {
      log.debug(
          "Bono {} sin compras con nominal y vencimiento: se conserva el valor previo.", symbol);
      return Optional.empty();
    }
    String currency =
        transactions.stream()
            .map(PortfolioTransactionSnapshot::currency)
            .filter(c -> c != null && !c.isBlank())
            .map(c -> c.trim().toUpperCase(Locale.ROOT))
            .findFirst()
            .orElse(USD);
    return Optional.of(new QuotedPrice(price.get(), currency, PriceSource.MARKET));
  }

  private Optional<BigDecimal> forexRate(String symbol) {
    String pair = symbol == null ? "" : symbol.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
    if (USD_MXN.equals(pair)) {
      return fxRatePort.usdMxnRate();
    }
    log.debug("Par de divisas {} sin fuente de precio: se conserva el valor previo.", symbol);
    return Optional.empty();
  }

  private static Optional<QuotedPrice> usd(Optional<BigDecimal> price) {
    return price.map(p -> new QuotedPrice(p, USD, PriceSource.MARKET));
  }
}
