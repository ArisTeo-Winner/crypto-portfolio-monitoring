package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.portfolio.application.port.in.GetPortfolioTotalHistoryUseCase;
import com.mx.cryptomonitor.portfolio.application.port.out.MarketPriceHistoryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioAssetUniversePort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioAssetUniversePort.PortfolioAssetReference;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.domain.engine.MwrEngine;
import com.mx.cryptomonitor.portfolio.domain.engine.PortfolioHoldingsAggregationEngine;
import com.mx.cryptomonitor.portfolio.domain.engine.TwrEngine;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataRateLimitException;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataServerException;
import com.mx.cryptomonitor.portfolio.domain.exception.UnknownAssetSymbolException;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;
import com.mx.cryptomonitor.portfolio.domain.model.ChartResolution;
import com.mx.cryptomonitor.portfolio.domain.model.ChartResolutionStrategy;
import com.mx.cryptomonitor.portfolio.domain.model.HistoricalPriceSeries;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioAccountingTransaction;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioAssetHistoryInput;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioHistoryResult;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;
import com.mx.cryptomonitor.portfolio.domain.model.Resolution;
import com.mx.cryptomonitor.portfolio.domain.model.ReturnMetrics;
import com.mx.cryptomonitor.portfolio.domain.model.TimeValuePoint;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class GetPortfolioTotalHistoryService implements GetPortfolioTotalHistoryUseCase {

  private static final int DOWNSAMPLE_THRESHOLD = 1200;
  private static final int DOWNSAMPLE_TARGET = 1000;
  private static final int COST_SCALE = 8;

  private static final StockSplitPort NO_SPLITS = symbol -> List.of();

  private final TransactionHistoryPort transactionHistoryPort;
  private final MarketPriceHistoryPort marketPriceHistoryPort;
  private final PortfolioAssetUniversePort portfolioAssetUniversePort;
  private final FxRateHistoryPort fxRateHistoryPort;
  private final StockSplitPort stockSplitPort;
  private final PortfolioHoldingsAggregationEngine aggregationEngine;
  private final ChartResolutionStrategy chartResolutionStrategy;
  private final TwrEngine twrEngine;
  private final MwrEngine mwrEngine;
  private final FixedIncomeSeriesBuilder fixedIncomeSeriesBuilder;
  // ADR-0034 F2: null mientras el almacén esté apagado; el total sigue con la cadena de siempre.
  private final DailyPriceHistoryStore dailyPriceStore;
  // ADR-0044: tipo de cambio de hoy para el punto de hoy en base MXN, el mismo de la tarjeta de
  // balance. null = el FIX más reciente.
  private final CurrencyConverter currencyConverter;

  @org.springframework.beans.factory.annotation.Autowired
  public GetPortfolioTotalHistoryService(
      TransactionHistoryPort transactionHistoryPort,
      MarketPriceHistoryPort marketPriceHistoryPort,
      PortfolioAssetUniversePort portfolioAssetUniversePort,
      FxRateHistoryPort fxRateHistoryPort,
      StockSplitPort stockSplitPort,
      org.springframework.beans.factory.ObjectProvider<DailyPriceHistoryStore> dailyPriceStore,
      CurrencyConverter currencyConverter) {
    this(
        transactionHistoryPort,
        marketPriceHistoryPort,
        portfolioAssetUniversePort,
        fxRateHistoryPort,
        stockSplitPort,
        dailyPriceStore.getIfAvailable(),
        currencyConverter);
  }

  public GetPortfolioTotalHistoryService(
      TransactionHistoryPort transactionHistoryPort,
      MarketPriceHistoryPort marketPriceHistoryPort,
      PortfolioAssetUniversePort portfolioAssetUniversePort,
      FxRateHistoryPort fxRateHistoryPort,
      StockSplitPort stockSplitPort) {
    this(
        transactionHistoryPort,
        marketPriceHistoryPort,
        portfolioAssetUniversePort,
        fxRateHistoryPort,
        stockSplitPort,
        (DailyPriceHistoryStore) null);
  }

  public GetPortfolioTotalHistoryService(
      TransactionHistoryPort transactionHistoryPort,
      MarketPriceHistoryPort marketPriceHistoryPort,
      PortfolioAssetUniversePort portfolioAssetUniversePort,
      FxRateHistoryPort fxRateHistoryPort,
      StockSplitPort stockSplitPort,
      DailyPriceHistoryStore dailyPriceStore) {
    this(
        transactionHistoryPort,
        marketPriceHistoryPort,
        portfolioAssetUniversePort,
        fxRateHistoryPort,
        stockSplitPort,
        dailyPriceStore,
        null);
  }

  public GetPortfolioTotalHistoryService(
      TransactionHistoryPort transactionHistoryPort,
      MarketPriceHistoryPort marketPriceHistoryPort,
      PortfolioAssetUniversePort portfolioAssetUniversePort,
      FxRateHistoryPort fxRateHistoryPort,
      StockSplitPort stockSplitPort,
      DailyPriceHistoryStore dailyPriceStore,
      CurrencyConverter currencyConverter) {
    this.dailyPriceStore = dailyPriceStore;
    this.currencyConverter = currencyConverter;
    this.transactionHistoryPort = transactionHistoryPort;
    this.marketPriceHistoryPort = marketPriceHistoryPort;
    this.portfolioAssetUniversePort = portfolioAssetUniversePort;
    this.fxRateHistoryPort = fxRateHistoryPort;
    this.stockSplitPort = stockSplitPort;
    this.aggregationEngine = new PortfolioHoldingsAggregationEngine();
    this.chartResolutionStrategy = new ChartResolutionStrategy();
    this.twrEngine = new TwrEngine();
    this.mwrEngine = new MwrEngine();
    this.fixedIncomeSeriesBuilder = new FixedIncomeSeriesBuilder();
  }

  public GetPortfolioTotalHistoryService(
      TransactionHistoryPort transactionHistoryPort,
      MarketPriceHistoryPort marketPriceHistoryPort,
      PortfolioAssetUniversePort portfolioAssetUniversePort,
      FxRateHistoryPort fxRateHistoryPort) {
    this(
        transactionHistoryPort,
        marketPriceHistoryPort,
        portfolioAssetUniversePort,
        fxRateHistoryPort,
        NO_SPLITS);
  }

  @Override
  public PortfolioHistoryResult getTotalHistory(
      UUID userId, String range, String assetTypes, String baseCurrency) {
    long started = System.nanoTime();
    String base = CurrencyConverter.normalize(baseCurrency);
    HoldingsHistoryRange parsedRange = HoldingsHistoryRange.parse(range);
    EnumSet<AssetType> requestedTypes = parseAssetTypes(assetTypes);

    List<PortfolioTransactionSnapshot> snapshots =
        filterByAssetTypes(transactionHistoryPort.getTransactionsByUser(userId), requestedTypes);

    // fromSafe descarta tipos sin soporte de precios (ej. BONOS) sin romper el flujo
    Map<AssetIdentity, List<PortfolioTransactionSnapshot>> snapshotsByAsset =
        snapshots.stream()
            .filter(s -> AssetType.fromSafe(s.assetType()).isPresent())
            .collect(
                java.util.stream.Collectors.groupingBy(
                    snapshot ->
                        new AssetIdentity(
                            AssetType.fromSafe(snapshot.assetType()).orElseThrow(),
                            snapshot.assetSymbol()),
                    LinkedHashMap::new,
                    java.util.stream.Collectors.toList()));

    portfolioAssetUniversePort.getAssetsByUser(userId).stream()
        .filter(asset -> requestedTypes == null || requestedTypes.contains(asset.assetType()))
        .map(this::toAssetIdentity)
        .forEach(identity -> snapshotsByAsset.putIfAbsent(identity, List.of()));

    Instant end = Instant.now();
    long todayAligned = alignToUtcDayStart(end.getEpochSecond());

    if (snapshotsByAsset.isEmpty()) {
      logGenerated(userId, parsedRange.value(), null, 0, 0, started);
      return new PortfolioHistoryResult(
          parsedRange.value(), parsedRange.resolution(), todayAligned, todayAligned, List.of());
    }

    Instant start = determineStart(parsedRange, snapshots, end);
    ChartResolution chartResolution = chartResolutionStrategy.resolve(start, end);

    // Memo por request: splitsFor(symbol) se resuelve una sola vez por simbolo (evita O(N)
    // lecturas a la DB con un heavy user). Local => thread-safe en este @Service singleton.
    Map<String, List<StockSplitData>> splitsBySymbol = new java.util.HashMap<>();
    FxToBase fx = new FxToBase(base, chartResolution.start());

    List<String> unavailableSymbols = new ArrayList<>();
    List<PortfolioAssetHistoryInput> assets =
        snapshotsByAsset.entrySet().stream()
            .map(
                entry ->
                    toAssetInput(
                        entry.getKey(),
                        entry.getValue(),
                        chartResolution,
                        unavailableSymbols,
                        splitsBySymbol,
                        fx))
            .filter(input -> !input.priceSeries().points().isEmpty())
            .sorted(Comparator.comparing(PortfolioAssetHistoryInput::symbol))
            .toList();

    List<TimeValuePoint> series =
        aggregationEngine.aggregate(assets, chartResolution.toAggregationResolution());

    // Remove any points that precede the chart start (safety net for ALL range alignment)
    long startEpoch = start.getEpochSecond();
    series = series.stream().filter(p -> p.time() >= startEpoch).toList();

    series = downsample(series);

    long from = series.isEmpty() ? todayAligned : series.get(0).time();
    long to = series.isEmpty() ? todayAligned : series.get(series.size() - 1).time();

    List<PortfolioAccountingTransaction> allTransactions =
        snapshots.stream()
            .map(snapshot -> toAccountingTransaction(snapshot, splitsBySymbol, base))
            .toList();
    ReturnMetrics returnMetrics = computeReturnMetrics(series, allTransactions, end);

    logGenerated(
        userId,
        parsedRange.value(),
        chartResolution.providerIntervalCode(),
        assets.size(),
        series.size(),
        started);
    return new PortfolioHistoryResult(
        parsedRange.value(),
        chartResolution.toAggregationResolution(),
        from,
        to,
        series,
        returnMetrics,
        unavailableSymbols);
  }

  private ReturnMetrics computeReturnMetrics(
      List<TimeValuePoint> series,
      List<PortfolioAccountingTransaction> transactions,
      Instant terminalDate) {
    if (series.isEmpty() || transactions.isEmpty()) {
      return null;
    }

    BigDecimal terminalValue = series.get(series.size() - 1).value();

    BigDecimal totalInvested =
        transactions.stream()
            .filter(tx -> "BUY".equalsIgnoreCase(tx.transactionType()))
            .map(PortfolioAccountingTransaction::settledCash)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

    BigDecimal sellProceeds =
        transactions.stream()
            .filter(tx -> "SELL".equalsIgnoreCase(tx.transactionType()))
            .map(PortfolioAccountingTransaction::settledCash)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

    // absoluteGain = current market value + realized proceeds − total cash deployed
    BigDecimal absoluteGain =
        terminalValue.add(sellProceeds).subtract(totalInvested).setScale(2, RoundingMode.HALF_UP);

    BigDecimal twr = twrEngine.calculate(series, transactions);
    BigDecimal mwr = mwrEngine.calculate(transactions, terminalValue, terminalDate);

    return new ReturnMetrics(
        twr, mwr, absoluteGain, totalInvested.setScale(2, RoundingMode.HALF_UP));
  }

  private Instant determineStart(
      HoldingsHistoryRange range, List<PortfolioTransactionSnapshot> snapshots, Instant end) {
    if (!range.isAll()) {
      return range.startFrom(end);
    }
    if (snapshots.isEmpty()) {
      return end.minus(Duration.ofDays(365));
    }
    long firstTxEpoch =
        snapshots.stream()
            .map(s -> s.transactionDate().toInstant().getEpochSecond())
            .min(Long::compareTo)
            .orElse(end.getEpochSecond() - Duration.ofDays(365).getSeconds());
    return Instant.ofEpochSecond(alignToUtcDayStart(firstTxEpoch));
  }

  private List<TimeValuePoint> downsample(List<TimeValuePoint> series) {
    if (series.size() <= DOWNSAMPLE_THRESHOLD) {
      return series;
    }
    // step >= 2 guarantees effective reduction; never produces more than ~DOWNSAMPLE_TARGET points
    int step = Math.max(2, series.size() / DOWNSAMPLE_TARGET);
    List<TimeValuePoint> result = new ArrayList<>(DOWNSAMPLE_TARGET + 2);
    result.add(series.get(0));
    for (int i = step; i < series.size() - 1; i += step) {
      result.add(series.get(i));
    }
    result.add(series.get(series.size() - 1));
    return result;
  }

  private static long alignToUtcDayStart(long epochSeconds) {
    return epochSeconds - (epochSeconds % 86400L);
  }

  private PortfolioAssetHistoryInput toAssetInput(
      AssetIdentity identity,
      List<PortfolioTransactionSnapshot> snapshots,
      ChartResolution chartResolution,
      List<String> unavailableSymbols,
      Map<String, List<StockSplitData>> splitsBySymbol,
      FxToBase fx) {
    List<PricePoint> prices;
    boolean usdBase = CurrencyConverter.USD.equals(fx.base());
    Optional<List<PricePoint>> stored =
        FixedIncomeSeriesBuilder.isAccrualValued(identity.assetType())
            ? Optional.empty()
            : stored(
                identity,
                snapshots,
                chartResolution,
                (listing, from) ->
                    usdBase
                        ? dailyPriceStore.seriesInUsd(listing, from)
                        : fx.convert(dailyPriceStore.series(listing, from), listing.currency()));
    if (FixedIncomeSeriesBuilder.isAccrualValued(identity.assetType())) {
      // Renta fija a descuento: valuación por devengo determinista, sin proveedor de mercado.
      List<PricePoint> accrued =
          fixedIncomeSeriesBuilder.build(snapshots, chartResolution.start(), chartResolution.end());
      prices =
          usdBase
              ? accruedSeriesInUsd(accrued, snapshots)
              : fx.convert(accrued, mxnOrUsd(snapshots));
    } else if (stored.isPresent()) {
      prices = stored.get();
    } else {
      try {
        // La cadena de proveedores cotiza en dólares (ADR-0044 D2).
        prices =
            fx.convert(
                marketPriceHistoryPort.getPriceHistory(
                    identity.assetType(), identity.symbol(), chartResolution),
                CurrencyConverter.USD);
      } catch (UnknownAssetSymbolException
          | MarketDataRateLimitException
          | MarketDataServerException e) {
        // Un activo cuyo proveedor falla no debe tumbar toda la gráfica: se omite y se
        // reporta como no disponible (respuesta parcial) en lugar de propagar un 502.
        log.warn(
            "portfolio.history.asset_unavailable symbol={} type={} reason={}",
            identity.symbol(),
            identity.assetType(),
            e.getMessage());
        unavailableSymbols.add(identity.symbol());
        prices = List.of();
      }
    }
    return new PortfolioAssetHistoryInput(
        identity.assetType(),
        identity.symbol(),
        snapshots.stream()
            .map(snapshot -> toAccountingTransaction(snapshot, splitsBySymbol, fx.base()))
            .toList(),
        new HistoricalPriceSeries(identity.assetType(), identity.symbol(), prices));
  }

  /**
   * ADR-0034 F2: acciones y ETF de un solo mercado salen del almacén de cierres, en la moneda base
   * (ADR-0044). El intradía de EUA y lo demás sigue con la cadena; en la BMV no hay intradía, así
   * que 1D usa los últimos cierres. Vacío = usar la cadena.
   */
  private Optional<List<PricePoint>> stored(
      AssetIdentity identity,
      List<PortfolioTransactionSnapshot> snapshots,
      ChartResolution chartResolution,
      java.util.function.BiFunction<PriceListing, LocalDate, List<PricePoint>> reader) {
    if (dailyPriceStore == null) {
      return Optional.empty();
    }
    Optional<PriceListing> listing =
        PriceListing.of(identity.symbol(), identity.assetType(), snapshots);
    if (listing.isEmpty()
        || (!PriceListing.MX.equals(listing.get().market())
            && chartResolution.toAggregationResolution() != Resolution.DAILY)) {
      return Optional.empty();
    }
    try {
      return Optional.of(
          reader.apply(
              listing.get(), chartResolution.start().atZone(ZoneOffset.UTC).toLocalDate()));
    } catch (RuntimeException ex) {
      log.warn(
          "Almacen de cierres no disponible para {}; se usa la cadena de proveedores: {}",
          identity.symbol(),
          ex.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  /**
   * El total suma en dólares y el costo de un bono en pesos ya se convirtió con el FIX de su
   * operación (ADR-0009); su serie devengada sale en pesos y se convierte con el FIX de cada día,
   * igual que los cierres de la BMV (ADR-0034 R6). Sin ningún tipo de cambio el costo tampoco se
   * convierte, así que la serie se deja en pesos para no mezclar monedas.
   */
  private List<PricePoint> accruedSeriesInUsd(
      List<PricePoint> series, List<PortfolioTransactionSnapshot> snapshots) {
    boolean mxn =
        snapshots.stream()
            .map(PortfolioTransactionSnapshot::currency)
            .anyMatch("MXN"::equalsIgnoreCase);
    if (series.isEmpty() || !mxn) {
      return series;
    }
    LocalDate first = utcDate(series.getFirst().time());
    LocalDate last = utcDate(series.getLast().time());
    NavigableMap<LocalDate, BigDecimal> fix = fxRateHistoryPort.usdMxnRatesBetween(first, last);
    BigDecimal fallback = fix.isEmpty() ? fxRateHistoryPort.usdMxnRateOn(last).orElse(null) : null;
    if (fix.isEmpty() && (fallback == null || fallback.signum() <= 0)) {
      return series;
    }
    List<PricePoint> converted = new ArrayList<>(series.size());
    for (PricePoint point : series) {
      BigDecimal rate = fallback;
      if (rate == null) {
        Map.Entry<LocalDate, BigDecimal> entry = fix.floorEntry(utcDate(point.time()));
        rate = (entry != null ? entry : fix.firstEntry()).getValue();
      }
      if (rate.signum() > 0) {
        converted.add(
            new PricePoint(
                point.time(), point.price().divide(rate, COST_SCALE, RoundingMode.HALF_UP)));
      }
    }
    return converted;
  }

  private static LocalDate utcDate(Instant instant) {
    return instant.atZone(ZoneOffset.UTC).toLocalDate();
  }

  /** Moneda de un bono: pesos si alguna de sus operaciones fue en pesos. */
  private static String mxnOrUsd(List<PortfolioTransactionSnapshot> snapshots) {
    return snapshots.stream()
            .map(PortfolioTransactionSnapshot::currency)
            .anyMatch(CurrencyConverter.MXN::equalsIgnoreCase)
        ? CurrencyConverter.MXN
        : CurrencyConverter.USD;
  }

  private PortfolioAccountingTransaction toAccountingTransaction(
      PortfolioTransactionSnapshot snapshot,
      Map<String, List<StockSplitData>> splitsBySymbol,
      String base) {
    String currency = snapshot.currency();
    BigDecimal usdMxnRate = resolveRateFor(snapshot, base);
    // ADR-0011 Fase 1b: la cantidad va en terminos post-split (el feed historico ya es
    // adjusted=true); el precio unitario se divide por el factor para dejar el costo invariante.
    List<StockSplitData> splits =
        splitsBySymbol.computeIfAbsent(
            snapshot.assetSymbol(), s -> SplitFactors.splitsOf(stockSplitPort, s));
    BigDecimal factor = SplitFactors.factorFor(splits, snapshot.transactionDate());
    return new PortfolioAccountingTransaction(
        snapshot.transactionDate().toInstant(),
        snapshot.assetSymbol(),
        AssetType.from(snapshot.assetType()),
        snapshot.transactionType(),
        SplitFactors.adjustQuantity(snapshot.quantity(), factor),
        SplitFactors.adjustPrice(
            toBaseCurrency(snapshot.pricePerUnit(), currency, base, usdMxnRate),
            factor,
            COST_SCALE),
        toBaseCurrency(snapshot.totalValue(), currency, base, usdMxnRate),
        toBaseCurrency(snapshot.fee(), currency, base, usdMxnRate),
        // ADR-0045 D2: el efectivo del comprobante, al tipo de cambio de su día como lo demás.
        toBaseCurrency(snapshot.settledCash(), currency, base, usdMxnRate));
  }

  // Tasa USD/MXN del día de la operación (ADR-0009); null si ya está en la base, si no es el par
  // USD/MXN o si no hay dato.
  private BigDecimal resolveRateFor(PortfolioTransactionSnapshot snapshot, String base) {
    if (!isUsdMxnPair(CurrencyConverter.normalize(snapshot.currency()), base)
        || snapshot.transactionDate() == null) {
      return null;
    }
    return fxRateHistoryPort.usdMxnRateOn(snapshot.transactionDate().toLocalDate()).orElse(null);
  }

  // Lleva un importe de la operación a la base con el tipo de cambio de su día (ADR-0044 D3). Una
  // operación en la base no se toca; sin tasa no se convierte.
  private static BigDecimal toBaseCurrency(
      BigDecimal amount, String currency, String base, BigDecimal usdMxnRate) {
    if (amount == null || usdMxnRate == null || usdMxnRate.signum() <= 0) {
      return amount;
    }
    return convertUsdMxn(amount, CurrencyConverter.normalize(currency), base, usdMxnRate);
  }

  private static boolean isUsdMxnPair(String from, String to) {
    return (CurrencyConverter.USD.equals(from) && CurrencyConverter.MXN.equals(to))
        || (CurrencyConverter.MXN.equals(from) && CurrencyConverter.USD.equals(to));
  }

  private static BigDecimal convertUsdMxn(
      BigDecimal amount, String from, String to, BigDecimal usdMxnRate) {
    if (CurrencyConverter.USD.equals(from) && CurrencyConverter.MXN.equals(to)) {
      return amount.multiply(usdMxnRate).setScale(COST_SCALE, RoundingMode.HALF_UP);
    }
    if (CurrencyConverter.MXN.equals(from) && CurrencyConverter.USD.equals(to)) {
      return amount.divide(usdMxnRate, COST_SCALE, RoundingMode.HALF_UP);
    }
    return amount;
  }

  /**
   * Tipos de cambio de una petición para llevar series de precios a la base (ADR-0044 D2): una
   * sola lectura del rango, compartida por todos los activos. Los días anteriores a hoy usan su
   * FIX (en fin de semana o festivo, el anterior); hoy usa el tipo de cambio de hoy, el mismo de
   * la tarjeta de balance, para que el último punto cuadre con ella. Una serie que ya está en la
   * base no se toca.
   */
  private final class FxToBase {

    private final String base;
    private final LocalDate from;
    private NavigableMap<LocalDate, BigDecimal> fix;
    private BigDecimal today;

    private FxToBase(String base, Instant from) {
      this.base = base;
      this.from = from.atZone(ZoneOffset.UTC).toLocalDate();
    }

    String base() {
      return base;
    }

    List<PricePoint> convert(List<PricePoint> series, String sourceCurrency) {
      String source = CurrencyConverter.normalize(sourceCurrency);
      if (series.isEmpty() || !isUsdMxnPair(source, base)) {
        return series;
      }
      load();
      LocalDate todayDate = LocalDate.now(ZoneOffset.UTC);
      List<PricePoint> converted = new ArrayList<>(series.size());
      for (PricePoint point : series) {
        BigDecimal rate = rateFor(point.time().atZone(ZoneOffset.UTC).toLocalDate(), todayDate);
        // Sin tipo de cambio el punto se omite: no se suma en otra moneda.
        if (rate != null && rate.signum() > 0) {
          converted.add(
              new PricePoint(point.time(), convertUsdMxn(point.price(), source, base, rate)));
        }
      }
      return converted;
    }

    private BigDecimal rateFor(LocalDate day, LocalDate todayDate) {
      if (!day.isBefore(todayDate) && today != null) {
        return today;
      }
      Map.Entry<LocalDate, BigDecimal> entry = fix.floorEntry(day);
      if (entry == null) {
        entry = fix.firstEntry();
      }
      return entry != null ? entry.getValue() : today;
    }

    private void load() {
      if (fix != null) {
        return;
      }
      LocalDate todayDate = LocalDate.now(ZoneOffset.UTC);
      fix =
          fxRateHistoryPort.usdMxnRatesBetween(
              from.isAfter(todayDate) ? todayDate : from, todayDate);
      today =
          currencyConverter != null
              ? currencyConverter.todayUsdMxnRate().orElse(null)
              : Optional.ofNullable(fix.lastEntry()).map(Map.Entry::getValue).orElse(null);
    }
  }

  private AssetIdentity toAssetIdentity(PortfolioAssetReference asset) {
    return new AssetIdentity(asset.assetType(), asset.symbol());
  }

  private List<PortfolioTransactionSnapshot> filterByAssetTypes(
      List<PortfolioTransactionSnapshot> snapshots, EnumSet<AssetType> requestedTypes) {
    // Siempre excluir tipos sin soporte de precios (ej. BONOS)
    if (requestedTypes == null) {
      return snapshots.stream().filter(s -> AssetType.fromSafe(s.assetType()).isPresent()).toList();
    }
    return snapshots.stream()
        .filter(s -> AssetType.fromSafe(s.assetType()).map(requestedTypes::contains).orElse(false))
        .toList();
  }

  private EnumSet<AssetType> parseAssetTypes(String assetTypes) {
    if (assetTypes == null || assetTypes.isBlank()) {
      return null;
    }
    EnumSet<AssetType> parsed = EnumSet.noneOf(AssetType.class);
    for (String rawType : assetTypes.split(",")) {
      String normalized = rawType.trim().toUpperCase(Locale.ROOT);
      if (!normalized.isBlank()) {
        parsed.add(AssetType.from(normalized));
      }
    }
    if (parsed.isEmpty()) {
      throw new IllegalArgumentException("assetTypes must contain at least one asset type");
    }
    return parsed;
  }

  private void logGenerated(
      UUID userId, String range, String interval, int assetCount, int points, long started) {
    long durationMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
    log.info(
        "portfolio.history.generated userId={} range={} interval={} points={} assetCount={} durationMs={}",
        userId,
        range,
        interval,
        points,
        assetCount,
        durationMs);
  }

  private record AssetIdentity(AssetType assetType, String symbol) {

    private AssetIdentity {
      symbol = symbol.trim().toUpperCase(Locale.ROOT);
    }
  }
}
