package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort.ListingStatus;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse.Group;
import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse.Reference;
import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse.Row;
import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse.Totals;
import com.mx.cryptomonitor.portfolio.application.port.in.GetDailySummaryUseCase;
import com.mx.cryptomonitor.portfolio.application.port.out.MarketPriceHistoryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.MoneyPresentationConverter.PresentationContext;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.PositionInput;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.PositionResult;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.Trade;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.TradeKind;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioInvalidRequestException;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;
import com.mx.cryptomonitor.portfolio.domain.model.ChartResolution;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Resumen del día (ADR-0046): por posición, el "ayer" y el "hoy" de su mercado (D2), y la cascada
 * del cambio en la moneda base (D3, D4). Se calcula al vuelo con las transacciones vigentes.
 *
 * <p>Las fechas de las operaciones se comparan por su fecha UTC, la misma regla de la gráfica: un
 * comprobante importado guarda su fecha de operación a las 00:00 UTC.
 */
@Slf4j
@Service
public class GetDailySummaryService implements GetDailySummaryUseCase {

  static final String NO_PREVIOUS_CLOSE = "NO_PREVIOUS_CLOSE";
  static final String NO_CURRENT_PRICE = "NO_CURRENT_PRICE";
  static final String NO_FX_RATE = "NO_FX_RATE";
  static final String SPLIT_TODAY = "SPLIT_TODAY";
  static final String BOUGHT_TODAY = "BOUGHT_TODAY";
  static final String UNEXPLAINED = "UNEXPLAINED";
  static final String DELISTED = "DELISTED";
  private static final String DELISTED_STATUS = "DELISTED";

  private static final String USD = CurrencyConverter.USD;
  private static final String MXN = CurrencyConverter.MXN;
  private static final int PRICE_SCALE = 8;
  private static final int FACTOR_SCALE = 12;
  // FIX hacia atrás suficiente para un "ayer" tras un puente largo.
  private static final int FX_LOOKBACK_DAYS = 20;
  // Hasta dónde atrás se puede pedir un día: acota lo que el almacén va a buscar a los proveedores.
  private static final Period MAX_LOOKBACK = Period.ofYears(1);

  private final TransactionHistoryPort transactionHistoryPort;
  private final DailyPriceHistoryStore dailyPriceStore;
  private final TradingSessionQueryPort sessions;
  private final MarketPriceHistoryPort marketPriceHistoryPort;
  private final CurrentAssetPriceResolver livePrices;
  private final StockSplitPort stockSplitPort;
  private final FxRateHistoryPort fxRateHistoryPort;
  private final CurrencyConverter currencyConverter;
  private final MoneyPresentationConverter presentationConverter;
  private final AssetCatalogQueryPort assetCatalog;
  private final PortfolioEntryRepository portfolioEntryRepository;
  private final Clock clock;
  private final PortfolioScopeResolver scopeResolver;
  private final DailySummaryCalculator calculator = new DailySummaryCalculator();
  private final FixedIncomeSeriesBuilder fixedIncome = new FixedIncomeSeriesBuilder();

  @org.springframework.beans.factory.annotation.Autowired
  public GetDailySummaryService(
      TransactionHistoryPort transactionHistoryPort,
      ObjectProvider<DailyPriceHistoryStore> dailyPriceStore,
      TradingSessionQueryPort sessions,
      MarketPriceHistoryPort marketPriceHistoryPort,
      CurrentAssetPriceResolver livePrices,
      StockSplitPort stockSplitPort,
      FxRateHistoryPort fxRateHistoryPort,
      CurrencyConverter currencyConverter,
      MoneyPresentationConverter presentationConverter,
      AssetCatalogQueryPort assetCatalog,
      PortfolioEntryRepository portfolioEntryRepository,
      Clock clock,
      ObjectProvider<PortfolioScopeResolver> scopeResolver) {
    this(
        transactionHistoryPort,
        dailyPriceStore.getIfAvailable(),
        sessions,
        marketPriceHistoryPort,
        livePrices,
        stockSplitPort,
        fxRateHistoryPort,
        currencyConverter,
        presentationConverter,
        assetCatalog,
        portfolioEntryRepository,
        clock,
        scopeResolver == null ? null : scopeResolver.getIfAvailable());
  }

  /**
   * @param dailyPriceStore null si el almacén de cierres está apagado
   */
  GetDailySummaryService(
      TransactionHistoryPort transactionHistoryPort,
      DailyPriceHistoryStore dailyPriceStore,
      TradingSessionQueryPort sessions,
      MarketPriceHistoryPort marketPriceHistoryPort,
      CurrentAssetPriceResolver livePrices,
      StockSplitPort stockSplitPort,
      FxRateHistoryPort fxRateHistoryPort,
      CurrencyConverter currencyConverter,
      MoneyPresentationConverter presentationConverter,
      AssetCatalogQueryPort assetCatalog,
      PortfolioEntryRepository portfolioEntryRepository,
      Clock clock) {
    this(
        transactionHistoryPort,
        dailyPriceStore,
        sessions,
        marketPriceHistoryPort,
        livePrices,
        stockSplitPort,
        fxRateHistoryPort,
        currencyConverter,
        presentationConverter,
        assetCatalog,
        portfolioEntryRepository,
        clock,
        null);
  }

  private GetDailySummaryService(
      TransactionHistoryPort transactionHistoryPort,
      DailyPriceHistoryStore dailyPriceStore,
      TradingSessionQueryPort sessions,
      MarketPriceHistoryPort marketPriceHistoryPort,
      CurrentAssetPriceResolver livePrices,
      StockSplitPort stockSplitPort,
      FxRateHistoryPort fxRateHistoryPort,
      CurrencyConverter currencyConverter,
      MoneyPresentationConverter presentationConverter,
      AssetCatalogQueryPort assetCatalog,
      PortfolioEntryRepository portfolioEntryRepository,
      Clock clock,
      PortfolioScopeResolver scopeResolver) {
    this.transactionHistoryPort = transactionHistoryPort;
    this.dailyPriceStore = dailyPriceStore;
    this.sessions = sessions;
    this.marketPriceHistoryPort = marketPriceHistoryPort;
    this.livePrices = livePrices;
    this.stockSplitPort = stockSplitPort;
    this.fxRateHistoryPort = fxRateHistoryPort;
    this.currencyConverter = currencyConverter;
    this.presentationConverter = presentationConverter;
    this.assetCatalog = assetCatalog;
    this.portfolioEntryRepository = portfolioEntryRepository;
    this.clock = clock;
    this.scopeResolver = scopeResolver;
  }

  @Override
  public DailySummaryResponse getDailySummary(
      UUID userId, LocalDate date, PresentationCurrency displayCurrency) {
    return getDailySummary(userId, PortfolioScope.overview(), date, displayCurrency);
  }

  @Override
  public DailySummaryResponse getDailySummary(
      UUID userId, PortfolioScope scope, LocalDate date, PresentationCurrency displayCurrency) {
    PresentationContext ctx = presentationConverter.resolve(displayCurrency);
    String base = ctx.currency().name();
    LocalDate todayUtc = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    // Un día viejo haría que el almacén pidiera a los proveedores años de cierres para leer dos.
    if (date != null && date.isBefore(todayUtc.minus(MAX_LOOKBACK))) {
      throw new PortfolioInvalidRequestException(
          "El resumen del día admite fechas de hasta un año atrás");
    }
    // Un día de hoy o futuro es "ahora": precio en vivo donde haya mercado abierto.
    boolean now = date == null || !date.isBefore(todayUtc);
    LocalDate anchor = now ? todayUtc : date;
    Fx fx = new Fx(base, now, anchor);

    Map<AssetKey, List<PortfolioTransactionSnapshot>> byAsset = new LinkedHashMap<>();
    List<PortfolioTransactionSnapshot> snapshots =
        scopeResolver != null
            ? transactionHistoryPort.getTransactionsByUserAndPortfolios(
                userId, scopeResolver.includedPortfolioIds(userId, scope))
            : transactionHistoryPort.getTransactionsByUser(userId);
    for (PortfolioTransactionSnapshot snapshot : snapshots) {
      Optional<AssetType> type = AssetType.fromSafe(snapshot.assetType());
      if (type.isEmpty() || snapshot.assetSymbol() == null || snapshot.transactionDate() == null) {
        continue;
      }
      byAsset
          .computeIfAbsent(
              new AssetKey(type.get(), snapshot.assetSymbol().trim().toUpperCase(Locale.ROOT)),
              k -> new ArrayList<>())
          .add(snapshot);
    }

    Map<String, Frozen> delisted = delistedPositions(userId, byAsset.keySet());
    List<RowOutcome> outcomes = new ArrayList<>();
    for (Map.Entry<AssetKey, List<PortfolioTransactionSnapshot>> entry : byAsset.entrySet()) {
      AssetKey key = entry.getKey();
      Frozen frozen = isEquity(key.type()) ? delisted.get(key.symbol()) : null;
      buildRow(userId, key, entry.getValue(), now, anchor, fx, frozen).ifPresent(outcomes::add);
    }
    return assemble(outcomes, ctx);
  }

  // ── Dados de baja (D2) ───────────────────────────────────────────────────────

  /**
   * Acciones y ETF que el catálogo marca como dados de baja (ADR-0040 F1), con su último valor
   * válido por título, el mismo de la tabla de posiciones ({@code currentValue / totalQuantity}).
   * Sin ese valor, el precio sale de la última operación (ver {@link #delistedWindow}).
   */
  private Map<String, Frozen> delistedPositions(UUID userId, Set<AssetKey> keys) {
    List<String> equities =
        keys.stream().filter(k -> isEquity(k.type())).map(AssetKey::symbol).distinct().toList();
    if (equities.isEmpty() || assetCatalog == null) {
      return Map.of();
    }
    Map<String, ListingStatus> statuses;
    try {
      statuses = assetCatalog.findListingStatusBySymbols(equities);
    } catch (RuntimeException ex) {
      log.warn("Resumen del dia sin estado de catalogo: {}", ex.getClass().getSimpleName());
      return Map.of();
    }
    Map<String, Frozen> delisted = new LinkedHashMap<>();
    if (statuses != null) {
      statuses.forEach(
          (symbol, status) -> {
            if (symbol != null
                && status != null
                && DELISTED_STATUS.equalsIgnoreCase(status.marketStatus())) {
              delisted.put(symbol.trim().toUpperCase(Locale.ROOT), new Frozen(null));
            }
          });
    }
    if (delisted.isEmpty() || portfolioEntryRepository == null) {
      return delisted;
    }
    for (PortfolioEntry entry : portfolioEntryRepository.findByUserId(userId)) {
      String symbol = upper(entry.getAssetSymbol());
      BigDecimal quantity = entry.getTotalQuantity();
      Frozen known = delisted.get(symbol);
      if (known != null
          && known.price() == null
          && entry.getCurrentValue() != null
          && quantity != null
          && quantity.signum() > 0) {
        delisted.put(
            symbol,
            new Frozen(
                entry.getCurrentValue().divide(quantity, PRICE_SCALE, RoundingMode.HALF_UP)));
      }
    }
    return delisted;
  }

  private static boolean isEquity(AssetType type) {
    return type == AssetType.STOCK || type == AssetType.ETF;
  }

  // ── Por posición ─────────────────────────────────────────────────────────────

  private Optional<RowOutcome> buildRow(
      UUID userId,
      AssetKey key,
      List<PortfolioTransactionSnapshot> snapshots,
      boolean now,
      LocalDate anchor,
      Fx fx,
      Frozen frozen) {
    Window window =
        frozen != null
            ? delistedWindow(key, snapshots, now, anchor, frozen)
            : windowFor(key, snapshots, now, anchor);
    List<StockSplitData> splits =
        window.listing() != null
            ? SplitFactors.splitsOf(stockSplitPort, window.listing().baseTicker())
            : List.of();

    BigDecimal qtyPrev = BigDecimal.ZERO;
    List<Trade> trades = new ArrayList<>();
    BigDecimal dividendsBase = BigDecimal.ZERO;
    boolean dividendWithoutFx = false;
    boolean boughtToday = false;
    for (PortfolioTransactionSnapshot s : snapshots) {
      LocalDate day = utcDate(s.transactionDate());
      String type = upper(s.transactionType());
      boolean inWindow = day.isAfter(window.previousDate()) && !day.isAfter(window.currentDate());
      if ("DIVIDEND".equals(type)) {
        if (inWindow) {
          BigDecimal k = fx.factorNow(CurrencyConverter.normalize(s.currency()));
          if (k == null) {
            dividendWithoutFx = true;
          } else {
            dividendsBase = dividendsBase.add(orZero(s.settledCash()).multiply(k));
          }
        }
        continue;
      }
      Optional<TradeKind> kind = tradeKind(type, s.transferType());
      if (kind.isEmpty() || day.isAfter(window.currentDate())) {
        continue;
      }
      BigDecimal factor = SplitFactors.factorFor(splits, s.transactionDate());
      BigDecimal qty = SplitFactors.adjustQuantity(orZero(s.quantity()), factor);
      if (!inWindow) {
        qtyPrev = qtyPrev.add(signed(kind.get(), qty));
        continue;
      }
      boughtToday |= kind.get() == TradeKind.BUY;
      trades.add(
          new Trade(
              kind.get(),
              qty,
              SplitFactors.adjustPrice(orZero(s.pricePerUnit()), factor, PRICE_SCALE),
              s.settledCash()));
    }

    if (qtyPrev.signum() <= 0 && trades.isEmpty() && dividendsBase.signum() == 0) {
      return Optional.empty();
    }
    qtyPrev = qtyPrev.max(BigDecimal.ZERO);

    List<String> flags = new ArrayList<>(window.flags());
    if (qtyPrev.signum() == 0 && boughtToday) {
      flags.add(BOUGHT_TODAY);
    }
    if (window.listing() != null
        && splits.stream()
            .map(StockSplitData::executionDate)
            .anyMatch(
                d ->
                    d != null
                        && d.isAfter(window.previousDate())
                        && !d.isAfter(window.currentDate()))) {
      flags.add(SPLIT_TODAY);
    }
    if (dividendWithoutFx) {
      flags.add(NO_FX_RATE);
    }

    boolean holdsOrTrades = qtyPrev.signum() > 0 || !trades.isEmpty();
    if (holdsOrTrades && qtyPrev.signum() > 0 && window.pricePrevious() == null) {
      flags.add(NO_PREVIOUS_CLOSE);
    }
    if (holdsOrTrades && window.priceCurrent() == null) {
      flags.add(NO_CURRENT_PRICE);
    }
    BigDecimal kPrev = fx.factorOn(window.currency(), window.previousDate());
    BigDecimal kNow = fx.factorFor(window.currency(), window.currentDate());
    if (holdsOrTrades && (kPrev == null || kNow == null) && !flags.contains(NO_FX_RATE)) {
      flags.add(NO_FX_RATE);
    }
    Reference reference =
        new Reference(window.kind(), window.previousDate(), window.currentDate(), window.live());
    if (isExcluded(flags)) {
      return Optional.of(
          RowOutcome.excluded(key, window, reference, qtyPrev, trades, flags, dividendsBase));
    }

    PositionResult result =
        calculator.calculate(
            new PositionInput(
                qtyPrev,
                window.pricePrevious(),
                orZero(window.priceCurrent()),
                trades,
                window.kind().equals(ACCRUAL),
                orOne(kPrev),
                orOne(kNow)));
    if (result.unexplained()) {
      flags.add(UNEXPLAINED);
      log.warn(
          "portfolio.daily_summary.unexplained userId={} symbol={} type={} date={}",
          userId,
          key.symbol(),
          key.type(),
          window.currentDate());
    }
    return Optional.of(
        RowOutcome.included(key, window, reference, result, flags, money(dividendsBase)));
  }

  private static boolean isExcluded(List<String> flags) {
    return flags.contains(NO_PREVIOUS_CLOSE)
        || flags.contains(NO_CURRENT_PRICE)
        || flags.contains(NO_FX_RATE);
  }

  // ── "Ayer" y "hoy" por tipo de activo (D2) ───────────────────────────────────

  private static final String PREVIOUS_SESSION = "PREVIOUS_SESSION";
  private static final String UTC_MIDNIGHT = "UTC_MIDNIGHT";
  private static final String ACCRUAL = "ACCRUAL";

  private Window windowFor(
      AssetKey key, List<PortfolioTransactionSnapshot> snapshots, boolean now, LocalDate anchor) {
    if (FixedIncomeSeriesBuilder.isAccrualValued(key.type())) {
      return accrualWindow(snapshots, anchor);
    }
    if (key.type() == AssetType.CRYPTO) {
      return cryptoWindow(key.symbol(), now, anchor);
    }
    Optional<PriceListing> listing = PriceListing.of(key.symbol(), key.type(), snapshots);
    if (listing.isPresent()) {
      return listedWindow(listing.get(), now, anchor);
    }
    // Sin listado de un solo mercado ni fuente diaria propia: no se inventa un cierre.
    return new Window(
        UTC_MIDNIGHT,
        anchor.minusDays(1),
        anchor,
        false,
        null,
        null,
        snapshotCurrency(snapshots),
        null,
        List.of(NO_PREVIOUS_CLOSE));
  }

  /**
   * La sesión a resumir y la anterior: la de hoy si el mercado está abierto; si no, la última
   * terminada (o, para un día pasado, ese día o el hábil anterior).
   */
  private Optional<SessionDates> sessionDates(String market, boolean now, LocalDate anchor) {
    Optional<LocalDate> tradingToday = now ? sessions.tradingToday(market) : Optional.empty();
    boolean live = now && tradingToday.isPresent() && sessions.isOpenNow(market);
    Optional<LocalDate> current;
    if (live) {
      current = tradingToday;
    } else if (now) {
      current = sessions.lastCompletedSession(market);
    } else {
      current =
          sessions.isClosedDay(market, anchor)
              ? sessions.previousSession(market, anchor)
              : Optional.of(anchor);
    }
    return current.flatMap(
        cur ->
            sessions
                .previousSession(market, cur)
                .map(prev -> new SessionDates(prev, cur, live, tradingToday.orElse(null))));
  }

  /**
   * Dado de baja: ya no cotiza, así que su valor se queda en el último válido y su cambio del día
   * es cero (D2). Entra al total para que el valor del portafolio no "pierda" la posición.
   */
  private Window delistedWindow(
      AssetKey key,
      List<PortfolioTransactionSnapshot> snapshots,
      boolean now,
      LocalDate anchor,
      Frozen frozen) {
    Optional<PriceListing> listing = PriceListing.of(key.symbol(), key.type(), snapshots);
    Optional<SessionDates> dates = listing.flatMap(l -> sessionDates(l.market(), now, anchor));
    BigDecimal price = frozen.price() != null ? frozen.price() : lastTradePrice(snapshots);
    return new Window(
        PREVIOUS_SESSION,
        dates.map(SessionDates::previous).orElse(anchor.minusDays(1)),
        dates.map(SessionDates::current).orElse(anchor),
        false,
        price,
        price,
        listing.map(PriceListing::currency).orElseGet(() -> snapshotCurrency(snapshots)),
        listing.orElse(null),
        List.of(DELISTED));
  }

  private static BigDecimal lastTradePrice(List<PortfolioTransactionSnapshot> snapshots) {
    return snapshots.stream()
        .filter(s -> tradeKind(upper(s.transactionType()), s.transferType()).isPresent())
        .filter(s -> s.pricePerUnit() != null && s.pricePerUnit().signum() > 0)
        .max(Comparator.comparing(PortfolioTransactionSnapshot::transactionDate))
        .map(PortfolioTransactionSnapshot::pricePerUnit)
        .orElse(null);
  }

  private Window listedWindow(PriceListing listing, boolean now, LocalDate anchor) {
    String market = listing.market();
    Optional<SessionDates> dates = sessionDates(market, now, anchor);
    if (dates.isEmpty()) {
      return new Window(
          PREVIOUS_SESSION,
          anchor.minusDays(1),
          anchor,
          false,
          null,
          null,
          listing.currency(),
          listing,
          List.of(NO_PREVIOUS_CLOSE));
    }
    LocalDate currentDate = dates.get().current();
    LocalDate previousDate = dates.get().previous();
    boolean live = dates.get().live();
    Map<LocalDate, BigDecimal> closes = storedCloses(listing, previousDate);
    BigDecimal priceCurrent = closes.get(currentDate);
    // Sesión de hoy aún sin barra guardada (en curso, o recién cerrada): el precio de hoy.
    if (priceCurrent == null && now && currentDate.equals(dates.get().tradingToday())) {
      priceCurrent =
          livePrices
              .currentQuote(listing.symbol(), AssetType.STOCK.name(), listing.mic(), List::of)
              .filter(q -> listing.currency().equalsIgnoreCase(q.currency()))
              .map(CurrentAssetPriceResolver.QuotedPrice::amount)
              .orElse(null);
    }
    return new Window(
        PREVIOUS_SESSION,
        previousDate,
        currentDate,
        live,
        closes.get(previousDate),
        priceCurrent,
        listing.currency(),
        listing,
        List.of());
  }

  private Map<LocalDate, BigDecimal> storedCloses(PriceListing listing, LocalDate from) {
    Map<LocalDate, BigDecimal> closes = new TreeMap<>();
    if (dailyPriceStore == null) {
      return closes;
    }
    try {
      for (PricePoint point : dailyPriceStore.series(listing, from)) {
        closes.put(utcDate(point.time()), point.price());
      }
    } catch (RuntimeException ex) {
      log.warn(
          "Resumen del dia sin cierres de {}: {}", listing.symbol(), ex.getClass().getSimpleName());
    }
    return closes;
  }

  /**
   * Cripto: el día va de 00:00 a 00:00 UTC. La vela diaria se etiqueta con su inicio y trae el
   * cierre: la del día anterior es el precio de las 00:00 de hoy.
   */
  private Window cryptoWindow(String symbol, boolean now, LocalDate anchor) {
    LocalDate previousDate = anchor.minusDays(1);
    Map<LocalDate, BigDecimal> candles = new TreeMap<>();
    Instant start = previousDate.minusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC);
    Instant end =
        now ? clock.instant() : anchor.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    try {
      for (PricePoint point :
          marketPriceHistoryPort.getPriceHistory(
              AssetType.CRYPTO,
              symbol,
              new ChartResolution(start, end, Duration.ofDays(1), "1d", 4))) {
        candles.put(utcDate(point.time()), point.price());
      }
    } catch (RuntimeException ex) {
      log.warn("Resumen del dia sin velas de {}: {}", symbol, ex.getClass().getSimpleName());
    }
    BigDecimal priceCurrent =
        now
            ? livePrices
                .currentQuote(symbol, AssetType.CRYPTO.name(), null, List::of)
                .filter(q -> USD.equalsIgnoreCase(q.currency()))
                .map(CurrentAssetPriceResolver.QuotedPrice::amount)
                .orElse(null)
            : candles.get(anchor);
    return new Window(
        UTC_MIDNIGHT,
        previousDate,
        anchor,
        now,
        candles.get(previousDate),
        priceCurrent,
        USD,
        null,
        List.of());
  }

  private Window accrualWindow(List<PortfolioTransactionSnapshot> snapshots, LocalDate anchor) {
    LocalDate previousDate = anchor.minusDays(1);
    List<PortfolioTransactionSnapshot> lots =
        snapshots.stream().filter(s -> !utcDate(s.transactionDate()).isAfter(anchor)).toList();
    BigDecimal previous =
        fixedIncome
            .accruedPriceAt(lots, previousDate.atStartOfDay().toInstant(ZoneOffset.UTC))
            .orElse(null);
    BigDecimal current =
        fixedIncome
            .accruedPriceAt(lots, anchor.atStartOfDay().toInstant(ZoneOffset.UTC))
            .orElse(null);
    String currency =
        snapshots.stream()
                .map(PortfolioTransactionSnapshot::currency)
                .anyMatch(MXN::equalsIgnoreCase)
            ? MXN
            : USD;
    return new Window(
        ACCRUAL, previousDate, anchor, false, previous, current, currency, null, List.of());
  }

  // ── Armado de la respuesta (D4, D6.2) ───────────────────────────────────────

  private DailySummaryResponse assemble(List<RowOutcome> outcomes, PresentationContext ctx) {
    Map<AssetType, List<RowOutcome>> byType = new EnumMap<>(AssetType.class);
    for (RowOutcome outcome : outcomes) {
      byType.computeIfAbsent(outcome.key().type(), t -> new ArrayList<>()).add(outcome);
    }
    List<Group> groups = new ArrayList<>();
    Accumulator grand = new Accumulator();
    for (Map.Entry<AssetType, List<RowOutcome>> entry : byType.entrySet()) {
      Accumulator subtotal = new Accumulator();
      List<Row> rows =
          entry.getValue().stream()
              .sorted(Comparator.comparing(o -> o.key().symbol()))
              .peek(subtotal::add)
              .peek(grand::add)
              .map(RowOutcome::row)
              .toList();
      groups.add(new Group(entry.getKey().name(), subtotal.totals(), rows));
    }
    List<String> missing =
        outcomes.stream()
            .filter(o -> o.row().flags().contains(NO_PREVIOUS_CLOSE))
            .map(o -> o.key().symbol())
            .sorted()
            .toList();
    boolean complete = outcomes.stream().noneMatch(o -> isExcluded(o.row().flags()));
    boolean live = outcomes.stream().anyMatch(o -> o.row().reference().live());
    return new DailySummaryResponse(
        clock.instant(),
        live ? "LIVE" : "CLOSED",
        complete,
        missing,
        presentationConverter.toEnvelope(ctx),
        grand.totals(),
        groups);
  }

  /** Suma renglones ya redondeados: el total es la suma de lo que se ve (D6.2). */
  private static final class Accumulator {
    private BigDecimal previousValue = zero();
    private BigDecimal currentValue = zero();
    private BigDecimal purchases = zero();
    private BigDecimal sales = zero();
    private BigDecimal priceMove = zero();
    private BigDecimal tradingResult = zero();
    private BigDecimal commissions = zero();
    private BigDecimal accruedInterest = zero();
    private BigDecimal fxEffect = zero();
    private BigDecimal other = zero();
    private BigDecimal dividends = zero();
    private BigDecimal dayChange = zero();

    void add(RowOutcome outcome) {
      dividends = dividends.add(outcome.dividends());
      if (outcome.result() == null) {
        return;
      }
      PositionResult r = outcome.result();
      previousValue = previousValue.add(r.valuePrevious());
      currentValue = currentValue.add(r.valueCurrent());
      purchases = purchases.add(r.purchases());
      sales = sales.add(r.sales());
      priceMove = priceMove.add(r.priceMove());
      tradingResult = tradingResult.add(r.tradingResult());
      commissions = commissions.add(r.commissions());
      accruedInterest = accruedInterest.add(r.accruedInterest());
      fxEffect = fxEffect.add(r.fxEffect());
      other = other.add(r.other());
      dayChange = dayChange.add(r.dayChange());
    }

    Totals totals() {
      BigDecimal dayGain = dayChange.add(dividends);
      return new Totals(
          previousValue,
          currentValue,
          purchases,
          sales,
          priceMove,
          tradingResult,
          commissions,
          accruedInterest,
          fxEffect,
          other,
          dividends,
          dayGain,
          DailySummaryCalculator.percent(dayGain, previousValue.add(purchases)));
    }
  }

  // ── Tipo de cambio ──────────────────────────────────────────────────────────

  /**
   * Factores de la moneda del listado a la base. "Ayer" usa el FIX de su fecha; "hoy" usa el tipo
   * de cambio de hoy si el resumen es de ahora, igual que la tarjeta de balance y el punto de hoy
   * de la gráfica (ADR-0044), o el FIX de su fecha si es un día pasado.
   */
  private final class Fx {
    private final String base;
    private final boolean now;
    private final LocalDate anchor;
    private NavigableMap<LocalDate, BigDecimal> fix;
    private Optional<BigDecimal> today;

    Fx(String base, boolean now, LocalDate anchor) {
      this.base = base;
      this.now = now;
      this.anchor = anchor;
    }

    BigDecimal factorNow(String currency) {
      return factorFor(currency, anchor);
    }

    BigDecimal factorFor(String currency, LocalDate currentDate) {
      if (base.equals(CurrencyConverter.normalize(currency))) {
        return BigDecimal.ONE;
      }
      if (now) {
        return factor(currency, todayRate().orElseGet(() -> fixOn(anchor)));
      }
      return factorOn(currency, currentDate);
    }

    BigDecimal factorOn(String currency, LocalDate date) {
      String from = CurrencyConverter.normalize(currency);
      if (base.equals(from)) {
        return BigDecimal.ONE;
      }
      return factor(from, fixOn(date));
    }

    private BigDecimal factor(String currency, BigDecimal usdMxn) {
      String from = CurrencyConverter.normalize(currency);
      if (base.equals(from)) {
        return BigDecimal.ONE;
      }
      if (usdMxn == null || usdMxn.signum() <= 0) {
        return null;
      }
      if (USD.equals(from) && MXN.equals(base)) {
        return usdMxn;
      }
      if (MXN.equals(from) && USD.equals(base)) {
        return BigDecimal.ONE.divide(usdMxn, FACTOR_SCALE, RoundingMode.HALF_UP);
      }
      return null;
    }

    private Optional<BigDecimal> todayRate() {
      if (today == null) {
        today = currencyConverter.todayUsdMxnRate().filter(r -> r.signum() > 0);
      }
      return today;
    }

    private BigDecimal fixOn(LocalDate date) {
      if (fix == null) {
        fix = fxRateHistoryPort.usdMxnRatesBetween(anchor.minusDays(FX_LOOKBACK_DAYS), anchor);
      }
      Map.Entry<LocalDate, BigDecimal> entry = fix.floorEntry(date);
      return entry != null ? entry.getValue() : null;
    }
  }

  // ── Tipos y utilidades ──────────────────────────────────────────────────────

  private record AssetKey(AssetType type, String symbol) {}

  /** Último valor válido por título de un dado de baja; null si no se conoce. */
  private record Frozen(BigDecimal price) {}

  /**
   * @param tradingToday hoy si hoy hay sesión; null si no
   */
  private record SessionDates(
      LocalDate previous, LocalDate current, boolean live, LocalDate tradingToday) {}

  /**
   * @param listing listado de acciones/ETF; null en cripto, bonos y activos sin listado
   * @param flags marcas que el propio "ayer/hoy" ya sabe (falta de calendario o de fuente)
   */
  private record Window(
      String kind,
      LocalDate previousDate,
      LocalDate currentDate,
      boolean live,
      BigDecimal pricePrevious,
      BigDecimal priceCurrent,
      String currency,
      PriceListing listing,
      List<String> flags) {}

  private record RowOutcome(AssetKey key, Row row, PositionResult result, BigDecimal dividends) {

    static RowOutcome included(
        AssetKey key,
        Window window,
        Reference reference,
        PositionResult r,
        List<String> flags,
        BigDecimal dividends) {
      Row row =
          new Row(
              key.symbol(),
              window.currency(),
              reference,
              r.quantityPrevious(),
              r.quantityCurrent(),
              window.pricePrevious(),
              window.priceCurrent(),
              r.valuePrevious(),
              r.valueCurrent(),
              r.purchases(),
              r.sales(),
              r.priceMove(),
              r.tradingResult(),
              r.commissions(),
              r.accruedInterest(),
              r.fxEffect(),
              r.other(),
              dividends,
              r.dayChange(),
              r.dayChangePercent(),
              List.copyOf(flags));
      return new RowOutcome(key, row, r, dividends);
    }

    /** Renglón fuera del total (D2): se muestra con sus marcas e importes del día en null. */
    static RowOutcome excluded(
        AssetKey key,
        Window window,
        Reference reference,
        BigDecimal quantityPrevious,
        List<Trade> trades,
        List<String> flags,
        BigDecimal dividendsBase) {
      BigDecimal quantityCurrent = quantityPrevious;
      for (Trade trade : trades) {
        quantityCurrent = quantityCurrent.add(signed(trade.kind(), orZero(trade.quantity())));
      }
      Row row =
          new Row(
              key.symbol(),
              window.currency(),
              reference,
              quantityPrevious,
              quantityCurrent.max(BigDecimal.ZERO),
              window.pricePrevious(),
              window.priceCurrent(),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              List.copyOf(flags));
      // Lo cobrado sí ocurrió aunque falte el precio: se suma al total si tiene tipo de cambio.
      BigDecimal dividends = flags.contains(NO_FX_RATE) ? zero() : money(dividendsBase);
      return new RowOutcome(key, row, null, dividends);
    }
  }

  private static Optional<TradeKind> tradeKind(String type, String transferType) {
    return switch (type) {
      case "BUY" -> Optional.of(TradeKind.BUY);
      case "SELL" -> Optional.of(TradeKind.SELL);
      case "TRANSFER" -> Optional.of(
          "TRANSFER_OUT".equalsIgnoreCase(transferType)
              ? TradeKind.TRANSFER_OUT
              : TradeKind.TRANSFER_IN);
      default -> Optional.empty();
    };
  }

  private static BigDecimal signed(TradeKind kind, BigDecimal quantity) {
    return kind == TradeKind.SELL || kind == TradeKind.TRANSFER_OUT ? quantity.negate() : quantity;
  }

  private static String snapshotCurrency(List<PortfolioTransactionSnapshot> snapshots) {
    return snapshots.stream()
        .map(PortfolioTransactionSnapshot::currency)
        .filter(c -> c != null && !c.isBlank())
        .findFirst()
        .map(CurrencyConverter::normalize)
        .orElse(USD);
  }

  private static LocalDate utcDate(OffsetDateTime dateTime) {
    return dateTime.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
  }

  private static LocalDate utcDate(Instant instant) {
    return instant.atZone(ZoneOffset.UTC).toLocalDate();
  }

  private static String upper(String value) {
    return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
  }

  private static BigDecimal money(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_UP);
  }

  private static BigDecimal zero() {
    return BigDecimal.ZERO.setScale(2);
  }

  private static BigDecimal orZero(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }

  private static BigDecimal orOne(BigDecimal value) {
    return value != null ? value : BigDecimal.ONE;
  }
}
