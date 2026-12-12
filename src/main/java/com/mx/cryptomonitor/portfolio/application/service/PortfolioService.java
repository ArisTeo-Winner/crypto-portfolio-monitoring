package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoHistoricalPricePoint;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoHistoricalPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioEntryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioTransactionCommand;
import com.mx.cryptomonitor.portfolio.application.port.in.SecurityPositionPort.SecurityPosition;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.domain.exception.InsufficientFundsException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioScopeInvalidException;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Proyección de posiciones y desempeño del portafolio.
 *
 * <p>Cada posición se calcula en su propia moneda (ADR-0032): MELIN comprada en pesos lleva su
 * costo, valor y P&L en pesos, y GOOGL comprada en dólares, en dólares. Solo al presentar se
 * convierte a la moneda del usuario: el costo con el tipo de cambio del día de cada compra y el
 * valor con el de hoy ({@link CurrencyConverter}).
 */
@Service
@Slf4j
public class PortfolioService
    implements PortfolioQueryPort,
        PortfolioEntryPort,
        com.mx.cryptomonitor.portfolio.application.port.in.SecurityPositionPort {
  private static final int MAX_RECONCILE_ATTEMPTS = 2;
  private static final int MONEY_SCALE = 2;
  private static final int COST_SCALE = 8;
  private static final Set<String> PORTFOLIO_TYPE_SCOPES =
      Set.of("CRYPTO", "STOCK", "ETF", "INDEX", "FIAT", "CASH");

  private final PortfolioEntryRepository portfolioEntryRepository;
  private final CurrentAssetPriceResolver currentAssetPriceResolver;
  private final AssetPricePort assetPricePort;
  private final CryptoHistoricalPricePort cryptoHistoricalPricePort;
  private final AssetCatalogQueryPort assetCatalogQueryPort;
  private final TransactionHistoryPort transactionHistoryPort;
  private final StockSplitPort stockSplitPort;
  private final CurrencyConverter currencyConverter;
  private final PortfolioScopeResolver scopeResolver;

  @Value("${portfolio.legacy-asset-type-scope.enabled:true}")
  private boolean legacyAssetTypeScopeEnabled = true;

  public PortfolioService(
      PortfolioEntryRepository portfolioEntryRepository,
      CurrentAssetPriceResolver currentAssetPriceResolver,
      AssetPricePort assetPricePort,
      CryptoHistoricalPricePort cryptoHistoricalPricePort,
      AssetCatalogQueryPort assetCatalogQueryPort,
      TransactionHistoryPort transactionHistoryPort,
      FxRateHistoryPort fxRateHistoryPort,
      StockSplitPort stockSplitPort) {
    this(
        portfolioEntryRepository,
        currentAssetPriceResolver,
        assetPricePort,
        cryptoHistoricalPricePort,
        assetCatalogQueryPort,
        transactionHistoryPort,
        stockSplitPort,
        new CurrencyConverter(null, fxRateHistoryPort),
        (PortfolioScopeResolver) null);
  }

  public PortfolioService(
      PortfolioEntryRepository portfolioEntryRepository,
      CurrentAssetPriceResolver currentAssetPriceResolver,
      AssetPricePort assetPricePort,
      CryptoHistoricalPricePort cryptoHistoricalPricePort,
      AssetCatalogQueryPort assetCatalogQueryPort,
      TransactionHistoryPort transactionHistoryPort,
      StockSplitPort stockSplitPort,
      CurrencyConverter currencyConverter) {
    this(
        portfolioEntryRepository,
        currentAssetPriceResolver,
        assetPricePort,
        cryptoHistoricalPricePort,
        assetCatalogQueryPort,
        transactionHistoryPort,
        stockSplitPort,
        currencyConverter,
        (PortfolioScopeResolver) null);
  }

  @Autowired
  public PortfolioService(
      PortfolioEntryRepository portfolioEntryRepository,
      CurrentAssetPriceResolver currentAssetPriceResolver,
      AssetPricePort assetPricePort,
      CryptoHistoricalPricePort cryptoHistoricalPricePort,
      AssetCatalogQueryPort assetCatalogQueryPort,
      TransactionHistoryPort transactionHistoryPort,
      StockSplitPort stockSplitPort,
      CurrencyConverter currencyConverter,
      ObjectProvider<PortfolioScopeResolver> scopeResolverProvider) {
    this(
        portfolioEntryRepository,
        currentAssetPriceResolver,
        assetPricePort,
        cryptoHistoricalPricePort,
        assetCatalogQueryPort,
        transactionHistoryPort,
        stockSplitPort,
        currencyConverter,
        scopeResolverProvider == null ? null : scopeResolverProvider.getIfAvailable());
  }

  private PortfolioService(
      PortfolioEntryRepository portfolioEntryRepository,
      CurrentAssetPriceResolver currentAssetPriceResolver,
      AssetPricePort assetPricePort,
      CryptoHistoricalPricePort cryptoHistoricalPricePort,
      AssetCatalogQueryPort assetCatalogQueryPort,
      TransactionHistoryPort transactionHistoryPort,
      StockSplitPort stockSplitPort,
      CurrencyConverter currencyConverter,
      PortfolioScopeResolver scopeResolver) {
    this.portfolioEntryRepository = portfolioEntryRepository;
    this.currentAssetPriceResolver = currentAssetPriceResolver;
    this.assetPricePort = assetPricePort;
    this.cryptoHistoricalPricePort = cryptoHistoricalPricePort;
    this.assetCatalogQueryPort = assetCatalogQueryPort;
    this.transactionHistoryPort = transactionHistoryPort;
    this.stockSplitPort = stockSplitPort;
    this.currencyConverter = currencyConverter;
    this.scopeResolver = scopeResolver;
  }

  @Override
  public List<PortfolioEntry> getPortfolioEntriesByUser(UUID userId) {
    return loadPersistedPortfolioEntries(userId);
  }

  @Override
  public List<PortfolioEntry> getPortfolioEntriesByPortfolios(
      UUID userId, Collection<UUID> portfolioIds) {
    if (portfolioIds == null || portfolioIds.isEmpty()) {
      return List.of();
    }
    return sortPortfolioEntries(portfolioEntryRepository.findByPortfolioIdIn(portfolioIds));
  }

  @Override
  public List<PortfolioEntry> getPortfolioEntriesByPortfoliosAndSymbol(
      UUID userId, Collection<UUID> portfolioIds, String assetSymbol) {
    if (portfolioIds == null || portfolioIds.isEmpty()) {
      return List.of();
    }
    String normalized = assetSymbol.trim().toUpperCase(Locale.ROOT);
    return sortPortfolioEntries(
        portfolioEntryRepository.findByPortfolioIdIn(portfolioIds).stream()
            .filter(e -> normalized.equalsIgnoreCase(e.getAssetSymbol()))
            .toList());
  }

  @Override
  public Optional<UUID> getPortfolioEntryIdByPortfolioAndSymbol(
      UUID userId, UUID portfolioId, String assetSymbol, String currency) {
    if (portfolioId == null) {
      return getPortfolioEntryIdByUserAndSymbol(userId, assetSymbol, currency);
    }
    String symbol = assetSymbol.trim().toUpperCase(Locale.ROOT);
    if (currency != null && !currency.isBlank()) {
      return portfolioEntryRepository
          .findByPortfolioIdAndAssetSymbolAndPositionCurrency(
              portfolioId, symbol, CurrencyConverter.normalize(currency))
          .map(PortfolioEntry::getPortfolioEntryId);
    }
    List<PortfolioEntry> entries =
        portfolioEntryRepository.findByPortfolioIdAndAssetSymbol(portfolioId, symbol);
    return entries.stream()
        .filter(entry -> CurrencyConverter.same(entry.getPositionCurrency(), CurrencyConverter.USD))
        .findFirst()
        .or(() -> sortPortfolioEntries(entries).stream().findFirst())
        .map(PortfolioEntry::getPortfolioEntryId);
  }

  /**
   * Con posiciones del mismo símbolo en dos monedas (NVDA en pesos y en dólares), la de dólares: es
   * la del listado de EUA, al que se refieren los eventos corporativos.
   */
  @Override
  public Optional<PortfolioEntry> getPortfolioEntryByUserAndSymbol(
      UUID userId, String assetSymbol) {
    List<PortfolioEntry> entries =
        portfolioEntryRepository.findByUserIdAndAssetSymbol(userId, assetSymbol.toUpperCase());
    return entries.stream()
        .filter(entry -> CurrencyConverter.same(entry.getPositionCurrency(), CurrencyConverter.USD))
        .findFirst()
        .or(() -> sortPortfolioEntries(entries).stream().findFirst());
  }

  @Override
  public Optional<PortfolioEntry> getPortfolioEntryByUserAndSymbol(
      UUID userId, String assetSymbol, String currency) {
    if (currency == null || currency.isBlank()) {
      return getPortfolioEntryByUserAndSymbol(userId, assetSymbol);
    }
    return portfolioEntryRepository.findByUserIdAndAssetSymbolAndPositionCurrency(
        userId, assetSymbol.toUpperCase(), CurrencyConverter.normalize(currency));
  }

  @Override
  public Optional<SecurityPosition> positionOf(UUID userId, String assetSymbol) {
    return getPortfolioEntryByUserAndSymbol(userId, assetSymbol)
        .map(entry -> new SecurityPosition(entry.getTotalQuantity(), entry.getTotalInvested()));
  }

  @Override
  public Optional<UUID> getPortfolioEntryIdByUserAndSymbol(UUID userId, String assetSymbol) {
    return getPortfolioEntryByUserAndSymbol(userId, assetSymbol)
        .map(PortfolioEntry::getPortfolioEntryId);
  }

  @Override
  public Optional<UUID> getPortfolioEntryIdByUserAndSymbol(
      UUID userId, String assetSymbol, String currency) {
    return getPortfolioEntryByUserAndSymbol(userId, assetSymbol, currency)
        .map(PortfolioEntry::getPortfolioEntryId);
  }

  /** Desempeño con los importes en dólares; ver la versión con moneda. */
  @Override
  public PortfolioHoldingsPerformanceResponse getHoldingsPerformanceByPortfolioId(
      UUID userId, String portfolioId, String period) {
    return getHoldingsPerformanceByPortfolioId(userId, portfolioId, period, CurrencyConverter.USD);
  }

  /**
   * Suma posiciones de varias monedas, así que todo se lleva a {@code baseCurrency} (ADR-0032 D5):
   * cada operación con el tipo de cambio de su día y el valor actual con el de hoy. Una posición en
   * la moneda base no se convierte.
   */
  @Override
  public PortfolioHoldingsPerformanceResponse getHoldingsPerformanceByPortfolioId(
      UUID userId, String portfolioId, String period, String baseCurrency) {
    String base = CurrencyConverter.normalize(baseCurrency);
    List<PortfolioTransactionSnapshot> snapshots;
    if (isLegacyAssetTypeScope(portfolioId)) {
      snapshots =
          filterSnapshotsByPortfolioScope(
              transactionHistoryPort.getTransactionsByUser(userId), portfolioId);
    } else if (scopeResolver != null) {
      // Antes de ADR-0052, ALL y DEFAULT significaban "todo el portafolio": en la transición
      // (hasta F4) siguen siendo Overview para no romper a clientes viejos.
      String scope = isLegacyOverviewAlias(portfolioId) ? null : portfolioId;
      PortfolioScope resolved = scopeResolver.resolve(userId, scope);
      List<UUID> portfolioIds = scopeResolver.includedPortfolioIds(userId, resolved);
      snapshots = transactionHistoryPort.getTransactionsByUserAndPortfolios(userId, portfolioIds);
    } else if (portfolioId == null
        || portfolioId.isBlank()
        || "OVERVIEW".equalsIgnoreCase(portfolioId.trim())
        || "ALL".equalsIgnoreCase(portfolioId.trim())
        || "DEFAULT".equalsIgnoreCase(portfolioId.trim())) {
      snapshots = transactionHistoryPort.getTransactionsByUser(userId);
    } else {
      throw new PortfolioScopeInvalidException(
          "El alcance portfolioId debe ser 'overview' o un UUID válido");
    }
    return computeHoldingsPerformance(snapshots, period, base);
  }

  @Override
  public PortfolioHoldingsPerformanceResponse getHoldingsPerformanceByScope(
      UUID userId, PortfolioScope scope, String period, String baseCurrency) {
    String base = CurrencyConverter.normalize(baseCurrency);
    List<PortfolioTransactionSnapshot> snapshots;
    if (scopeResolver != null) {
      List<UUID> portfolioIds = scopeResolver.includedPortfolioIds(userId, scope);
      snapshots = transactionHistoryPort.getTransactionsByUserAndPortfolios(userId, portfolioIds);
    } else {
      snapshots = transactionHistoryPort.getTransactionsByUser(userId);
    }
    return computeHoldingsPerformance(snapshots, period, base);
  }

  @Override
  public boolean isLegacyOverviewAlias(String rawScope) {
    if (!legacyAssetTypeScopeEnabled || rawScope == null) {
      return false;
    }
    String normalized = rawScope.trim().toUpperCase(Locale.ROOT);
    return "ALL".equals(normalized) || "DEFAULT".equals(normalized);
  }

  @Override
  public boolean isLegacyAssetTypeScope(String rawScope) {
    if (!legacyAssetTypeScopeEnabled || rawScope == null || rawScope.isBlank()) {
      return false;
    }
    String normalized = rawScope.trim().toUpperCase(Locale.ROOT);
    return PORTFOLIO_TYPE_SCOPES.contains(normalized)
        || "STOCKS".equals(normalized)
        || "ETFS".equals(normalized);
  }

  private PortfolioHoldingsPerformanceResponse computeHoldingsPerformance(
      List<PortfolioTransactionSnapshot> snapshots, String period, String base) {

    if (snapshots.isEmpty()) {
      return new PortfolioHoldingsPerformanceResponse(
          List.of(),
          false,
          scaleCurrency(BigDecimal.ZERO),
          scaleCurrency(BigDecimal.ZERO),
          scaleCurrency(BigDecimal.ZERO),
          null);
    }

    HoldingsPerformanceAccumulator accumulator = new HoldingsPerformanceAccumulator();
    java.util.Map<String, List<com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData>>
        splitsBySymbol = new java.util.HashMap<>();

    for (PortfolioTransactionSnapshot snapshot : snapshots) {
      PerformanceAssetState assetState = stateOf(accumulator, snapshot);
      applyPerformanceSnapshot(accumulator, assetState, snapshot, splitsBySymbol, base);
    }

    List<PortfolioHoldingsPerformanceResponse.SeriesPoint> series =
        buildHoldingsSeries(snapshots, accumulator.assetsBySymbol, period, base);

    BigDecimal currentValue =
        calculateMarkedValue(accumulator.assetsBySymbol, snapshots, true, base);
    addOrReplaceSeriesPoint(series, now(), currentValue);

    BigDecimal costBasis =
        scaleCurrency(
            accumulator.assetsBySymbol.values().stream()
                .map(assetState -> assetState.totalBuyCostBasis)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    BigDecimal unrealizedProfit =
        calculateUnrealizedProfit(accumulator.assetsBySymbol, currentValue);
    BigDecimal realizedPnl = scaleCurrency(accumulator.realizedProfit);
    BigDecimal unrealizedPnl = scaleCurrency(unrealizedProfit);
    BigDecimal allTimeProfit = scaleCurrency(accumulator.realizedProfit.add(unrealizedProfit));
    BigDecimal allTimeProfitPercent = calculateAllTimeProfitPercent(allTimeProfit, costBasis);
    BigDecimal dividendIncome = scaleCurrency(accumulator.dividendIncome);
    BigDecimal totalReturn = scaleCurrency(allTimeProfit.add(dividendIncome));
    BigDecimal totalReturnPercent = calculateAllTimeProfitPercent(totalReturn, costBasis);
    LocalDate firstTransactionDate = snapshots.getFirst().transactionDate().toLocalDate();
    List<PortfolioHoldingsPerformanceResponse.SeriesPoint> filteredSeries =
        filterSeriesByPeriod(series, period);
    boolean isProfit =
        filteredSeries.size() > 1
            && filteredSeries
                    .get(filteredSeries.size() - 1)
                    .value()
                    .compareTo(filteredSeries.getFirst().value())
                > 0;

    return new PortfolioHoldingsPerformanceResponse(
        filteredSeries,
        isProfit,
        allTimeProfit,
        allTimeProfitPercent,
        costBasis,
        firstTransactionDate,
        null,
        dividendIncome,
        totalReturn,
        totalReturnPercent,
        realizedPnl,
        unrealizedPnl);
  }

  @Override
  public Optional<BigDecimal> getCurrentCryptoPrice(String assetSymbol) {
    return assetPricePort.getCryptoPriceAmount(assetSymbol).blockOptional();
  }

  @Override
  public LocalDateTime now() {
    return LocalDateTime.now();
  }

  @Override
  @Transactional
  public UUID applyTransaction(UUID userId, PortfolioTransactionCommand command) {
    if ("DIVIDEND".equalsIgnoreCase(command.transactionType())) {
      Optional<PortfolioEntry> holding = findDividendHolding(userId, command);
      if (holding.isPresent()) {
        return holding.get().getPortfolioEntryId();
      }
    }
    PortfolioEntry portfolioEntry = getOrCreatePortfolioEntry(userId, command);
    updatePortfolioEntry(portfolioEntry, command);
    return portfolioEntryRepository.save(portfolioEntry).getPortfolioEntryId();
  }

  @Override
  public void reconcilePortfolio(UUID userId) {
    reconcilePortfolioProjectionWithRetry(userId);
  }

  protected List<PortfolioEntry> reconcilePortfolioProjectionWithRetry(UUID userId) {
    ObjectOptimisticLockingFailureException lastFailure = null;

    for (int attempt = 1; attempt <= MAX_RECONCILE_ATTEMPTS; attempt++) {
      try {
        return reconcilePortfolioProjection(userId);
      } catch (ObjectOptimisticLockingFailureException ex) {
        lastFailure = ex;
        log.warn(
            "Conflicto optimista al reconciliar portfolio de usuario {}. Reintentando {}/{}.",
            userId,
            attempt,
            MAX_RECONCILE_ATTEMPTS);
      }
    }

    log.warn(
        "Se devolvera la proyeccion persistida del portfolio para {} tras agotar los reintentos de reconciliacion. Ultimo conflicto: {}",
        userId,
        lastFailure != null ? lastFailure.getClass().getSimpleName() : "desconocido");
    return loadPersistedPortfolioEntries(userId);
  }

  protected List<PortfolioEntry> reconcilePortfolioProjection(UUID userId) {
    List<PortfolioTransactionSnapshot> transactions =
        transactionHistoryPort.getTransactionsByUser(userId);
    List<PortfolioEntry> existingEntries = portfolioEntryRepository.findByUserId(userId);

    if (transactions.isEmpty()) {
      if (!existingEntries.isEmpty()) {
        portfolioEntryRepository.deleteAllInBatch(existingEntries);
      }
      return List.of();
    }

    // ADR-0032 D2 + ADR-0052 R6: la posición es portafolio + símbolo + moneda.
    Map<String, PortfolioEntry> existingByPosition =
        existingEntries.stream()
            .collect(
                Collectors.toMap(
                    PortfolioService::reconcileKey, entry -> entry, (left, right) -> left));

    Map<String, List<PortfolioTransactionSnapshot>> transactionsByPosition =
        transactions.stream()
            .collect(
                Collectors.groupingBy(
                    PortfolioService::reconcileKey, LinkedHashMap::new, Collectors.toList()));
    // Un dividendo no crea posición (ADR-0053 D4): hoy se registra en la moneda declarada, que en
    // un valor del SIC (dólares) no es la de la posición (pesos).
    transactionsByPosition
        .values()
        .removeIf(
            snapshots ->
                snapshots.stream().allMatch(s -> "DIVIDEND".equalsIgnoreCase(s.transactionType())));
    adoptMislabeledEntries(existingByPosition, transactionsByPosition.keySet());

    List<PortfolioEntry> rebuiltEntries = new ArrayList<>();
    List<PortfolioEntry> entriesToPersist = new ArrayList<>();

    transactionsByPosition.forEach(
        (position, snapshots) -> {
          PortfolioEntry existingEntry = existingByPosition.get(position);
          PortfolioProjectionState originalState = PortfolioProjectionState.from(existingEntry);
          PortfolioEntry rebuiltEntry = rebuildPortfolioEntry(userId, existingEntry, snapshots);

          if (rebuiltEntry.getTotalQuantity().compareTo(BigDecimal.ZERO) > 0) {
            rebuiltEntries.add(rebuiltEntry);
            if (existingEntry == null || hasProjectionChanged(originalState, rebuiltEntry)) {
              rebuiltEntry.setUpdatedAt(LocalDateTime.now());
              entriesToPersist.add(rebuiltEntry);
            }
          }
        });

    Set<String> rebuiltPositions =
        rebuiltEntries.stream().map(PortfolioService::reconcileKey).collect(Collectors.toSet());

    List<PortfolioEntry> staleEntries =
        existingEntries.stream()
            .filter(existing -> !rebuiltPositions.contains(reconcileKey(existing)))
            .toList();

    if (!staleEntries.isEmpty()) {
      portfolioEntryRepository.deleteAllInBatch(staleEntries);
    }

    if (!entriesToPersist.isEmpty()) {
      portfolioEntryRepository.saveAll(entriesToPersist);
    }

    return sortPortfolioEntries(rebuiltEntries);
  }

  /**
   * Una fila cuya moneda no tiene operaciones es la misma posición con la moneda equivocada (la
   * migración de ADR-0032 D2 marcó USD todas las existentes): se reutiliza para no cambiar el ID al
   * que apuntan sus operaciones. Su listado era el de la otra moneda y se vuelve a sellar.
   */
  private static void adoptMislabeledEntries(
      Map<String, PortfolioEntry> existingByPosition, Set<String> positions) {
    for (String position : positions) {
      if (existingByPosition.containsKey(position)) {
        continue;
      }
      String symbolPrefix = position.substring(0, position.lastIndexOf('|') + 1);
      existingByPosition.keySet().stream()
          .filter(key -> key.startsWith(symbolPrefix) && !positions.contains(key))
          .findFirst()
          .ifPresent(key -> existingByPosition.put(position, existingByPosition.remove(key)));
    }
  }

  private static String reconcileKey(PortfolioTransactionSnapshot snapshot) {
    return reconcileKey(snapshot.portfolioId(), snapshot.assetSymbol(), snapshot.currency());
  }

  private static String reconcileKey(PortfolioEntry entry) {
    return reconcileKey(
        entry.getPortfolioId(), entry.getAssetSymbol(), entry.getPositionCurrency());
  }

  private static String reconcileKey(UUID portfolioId, String symbol, String currency) {
    String prefix = portfolioId == null ? "DEFAULT" : portfolioId.toString();
    return prefix + "|" + positionKey(symbol, currency);
  }

  private static String positionKey(PortfolioTransactionSnapshot snapshot) {
    return positionKey(snapshot.assetSymbol(), snapshot.currency());
  }

  private static String positionKey(PortfolioEntry entry) {
    return positionKey(entry.getAssetSymbol(), entry.getPositionCurrency());
  }

  private static String positionKey(String symbol, String currency) {
    return symbol.toUpperCase(Locale.ROOT) + "|" + CurrencyConverter.normalize(currency);
  }

  /**
   * Costo de cada posición en {@code targetCurrency} con el tipo de cambio del día de cada
   * operación (ADR-0032 D5), para presentarla en la moneda del usuario. Solo incluye las posiciones
   * en otra moneda: las demás ya están en la moneda pedida. Se calcula al vuelo desde el ledger; no
   * se guarda una segunda copia del costo que pueda desincronizarse.
   */
  public Map<UUID, ConvertedCost> costIn(
      UUID userId, List<PortfolioEntry> entries, String targetCurrency) {
    String target = CurrencyConverter.normalize(targetCurrency);
    List<PortfolioEntry> foreign =
        entries.stream()
            .filter(e -> e.getPortfolioEntryId() != null)
            .filter(e -> !CurrencyConverter.same(e.getPositionCurrency(), target))
            .toList();
    if (foreign.isEmpty()) {
      return Map.of();
    }
    Map<String, List<PortfolioTransactionSnapshot>> byPosition =
        transactionHistoryPort.getTransactionsByUser(userId).stream()
            .collect(
                Collectors.groupingBy(
                    PortfolioService::reconcileKey, LinkedHashMap::new, Collectors.toList()));
    Map<UUID, ConvertedCost> costs = new java.util.HashMap<>();
    for (PortfolioEntry entry : foreign) {
      List<PortfolioTransactionSnapshot> snapshots = byPosition.get(reconcileKey(entry));
      if (snapshots == null || snapshots.isEmpty()) {
        continue;
      }
      PortfolioEntry replay = PortfolioEntry.builder().build();
      replay.setTotalQuantity(BigDecimal.ZERO);
      replay.setTotalInvested(BigDecimal.ZERO);
      replay.setAveragePricePerUnit(BigDecimal.ZERO);
      List<com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData> splits =
          SplitFactors.splitsOf(stockSplitPort, entry.getAssetSymbol());
      AmountConversion toTarget =
          (amount, snapshot) ->
              currencyConverter
                  .atTradeDate(amount, snapshot.currency(), target, tradeDate(snapshot))
                  .orElse(null);
      boolean complete = true;
      for (PortfolioTransactionSnapshot snapshot : snapshots) {
        complete &= applySnapshot(replay, snapshot, splits, toTarget);
      }
      if (complete) {
        costs.put(
            entry.getPortfolioEntryId(),
            new ConvertedCost(
                replay.getTotalInvested().setScale(MONEY_SCALE, RoundingMode.HALF_UP),
                replay.getAveragePricePerUnit(),
                replay.getLastTransactionPrice()));
      }
    }
    return costs;
  }

  /** Costo de una posición convertido a otra moneda con el tipo de cambio de cada operación. */
  public record ConvertedCost(
      BigDecimal totalInvested, BigDecimal averagePricePerUnit, BigDecimal lastTransactionPrice) {}

  /** Convierte un importe de una operación; null = no hay tipo de cambio para convertirlo. */
  @FunctionalInterface
  private interface AmountConversion {
    BigDecimal convert(BigDecimal amount, PortfolioTransactionSnapshot snapshot);
  }

  private static final AmountConversion NATIVE = (amount, snapshot) -> amount;

  private static LocalDate tradeDate(PortfolioTransactionSnapshot snapshot) {
    return snapshot.transactionDate() == null ? null : snapshot.transactionDate().toLocalDate();
  }

  private List<PortfolioEntry> loadPersistedPortfolioEntries(UUID userId) {
    return sortPortfolioEntries(portfolioEntryRepository.findByUserId(userId));
  }

  private List<PortfolioEntry> sortPortfolioEntries(List<PortfolioEntry> entries) {
    return entries.stream()
        .sorted(
            Comparator.comparing(
                    PortfolioEntry::getCurrentValue, Comparator.nullsLast(BigDecimal::compareTo))
                .reversed()
                .thenComparing(PortfolioEntry::getAssetSymbol))
        .toList();
  }

  private PortfolioEntry rebuildPortfolioEntry(
      UUID userId, PortfolioEntry existingEntry, List<PortfolioTransactionSnapshot> snapshots) {
    Optional<BigDecimal> persistedPriceFallback = derivePersistedUnitPrice(existingEntry);

    PortfolioEntry entry =
        existingEntry != null
            ? existingEntry
            : PortfolioEntry.builder()
                .userId(userId)
                .assetSymbol(snapshots.getFirst().assetSymbol().toUpperCase())
                .build();

    entry.setUserId(userId);
    if (snapshots.getFirst().portfolioId() != null) {
      entry.setPortfolioId(snapshots.getFirst().portfolioId());
    }
    entry.setAssetSymbol(snapshots.getFirst().assetSymbol().toUpperCase());
    entry.setAssetType(snapshots.getLast().assetType());
    String currency = CurrencyConverter.normalize(snapshots.getFirst().currency());
    if (!CurrencyConverter.same(entry.getPositionCurrency(), currency)) {
      entry.setPositionCurrency(currency);
      entry.setShareClassFigi(null);
      entry.setCompositeFigi(null);
      entry.setMic(null);
      entry.setQuoteCurrency(null);
    }
    entry.setTotalQuantity(BigDecimal.ZERO);
    entry.setTotalInvested(BigDecimal.ZERO);
    entry.setAveragePricePerUnit(BigDecimal.ZERO);

    // Un solo simbolo por entry: resolver splitsFor(symbol) una vez y reutilizar en el loop.
    List<com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData> splits =
        SplitFactors.splitsOf(stockSplitPort, snapshots.getFirst().assetSymbol());
    for (PortfolioTransactionSnapshot snapshot : snapshots) {
      applySnapshot(entry, snapshot, splits, NATIVE);
    }

    String mic = entry.getMic() != null ? entry.getMic() : snapshots.getLast().mic();
    BigDecimal currentPrice =
        currentPriceIn(
                entry.getPositionCurrency(),
                entry.getAssetSymbol(),
                entry.getAssetType(),
                mic,
                () -> snapshots)
            .or(
                () ->
                    Optional.ofNullable(
                        entry.getLastTransactionPrice())) // Usar último precio como 1er fallback
            .or(() -> persistedPriceFallback)
            .orElse(BigDecimal.ZERO);

    entry.setCurrentValue(
        entry.getTotalQuantity().multiply(currentPrice).setScale(2, RoundingMode.HALF_UP));
    entry.setTotalProfitLoss(
        entry
            .getCurrentValue()
            .subtract(entry.getTotalInvested())
            .setScale(2, RoundingMode.HALF_UP));

    return entry;
  }

  private boolean hasProjectionChanged(PortfolioProjectionState original, PortfolioEntry rebuilt) {
    return original == null || !original.matches(rebuilt);
  }

  private static boolean sameText(Object left, Object right) {
    return left == null ? right == null : left.equals(right);
  }

  private static boolean sameAmount(BigDecimal left, BigDecimal right) {
    if (left == null) {
      return right == null;
    }
    if (right == null) {
      return false;
    }
    return left.compareTo(right) == 0;
  }

  private record PortfolioProjectionState(
      UUID userId,
      String assetSymbol,
      String assetType,
      String positionCurrency,
      BigDecimal totalQuantity,
      BigDecimal totalInvested,
      BigDecimal averagePricePerUnit,
      BigDecimal lastTransactionPrice,
      BigDecimal currentValue,
      BigDecimal totalProfitLoss) {

    static PortfolioProjectionState from(PortfolioEntry entry) {
      if (entry == null) {
        return null;
      }
      return new PortfolioProjectionState(
          entry.getUserId(),
          entry.getAssetSymbol(),
          entry.getAssetType(),
          entry.getPositionCurrency(),
          entry.getTotalQuantity(),
          entry.getTotalInvested(),
          entry.getAveragePricePerUnit(),
          entry.getLastTransactionPrice(),
          entry.getCurrentValue(),
          entry.getTotalProfitLoss());
    }

    boolean matches(PortfolioEntry entry) {
      return sameText(userId, entry.getUserId())
          && sameText(assetSymbol, entry.getAssetSymbol())
          && sameText(assetType, entry.getAssetType())
          && sameText(positionCurrency, entry.getPositionCurrency())
          && sameAmount(totalQuantity, entry.getTotalQuantity())
          && sameAmount(totalInvested, entry.getTotalInvested())
          && sameAmount(averagePricePerUnit, entry.getAveragePricePerUnit())
          && sameAmount(lastTransactionPrice, entry.getLastTransactionPrice())
          && sameAmount(currentValue, entry.getCurrentValue())
          && sameAmount(totalProfitLoss, entry.getTotalProfitLoss());
    }
  }

  /**
   * @param conversion moneda de los importes: {@link #NATIVE} para la posición (ADR-0032 D3), o la
   *     moneda del usuario con el tipo de cambio del día de la operación para presentarla
   * @return false si algún importe no se pudo convertir (se toma sin convertir)
   */
  private boolean applySnapshot(
      PortfolioEntry entry,
      PortfolioTransactionSnapshot snapshot,
      List<com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData> splits,
      AmountConversion conversion) {
    // Ajuste por split (ADR-0011): la cantidad de una operacion anterior a un split se multiplica
    // por el factor y el precio unitario se divide; totalValue (price*qty) no cambia. Por fecha de
    // la operacion, no por fecha de registro.
    BigDecimal splitFactor = SplitFactors.factorFor(splits, snapshot.transactionDate());
    BigDecimal quantity = applySplitToQuantity(snapshot.quantity(), splitFactor);
    BigDecimal rawTotal = normalizeAmount(snapshot.totalValue());
    BigDecimal rawPrice = normalizeAmount(snapshot.pricePerUnit());
    BigDecimal convertedTotal = conversion.convert(rawTotal, snapshot);
    BigDecimal convertedPrice = conversion.convert(rawPrice, snapshot);
    BigDecimal rawCash = normalizeAmount(snapshot.settledCash());
    BigDecimal convertedCash = conversion.convert(rawCash, snapshot);
    boolean converted = convertedTotal != null && convertedPrice != null && convertedCash != null;
    BigDecimal totalValue = convertedTotal != null ? convertedTotal : rawTotal;
    BigDecimal settledCash = convertedCash != null ? convertedCash : rawCash;
    BigDecimal unitPrice =
        applySplitToPrice(convertedPrice != null ? convertedPrice : rawPrice, splitFactor);
    PortfolioTransactionCommand command =
        new PortfolioTransactionCommand(
            snapshot.assetSymbol().toUpperCase(),
            snapshot.assetType(),
            snapshot.transactionType(),
            snapshot.transferType(),
            quantity,
            totalValue,
            unitPrice);

    if ("BUY".equalsIgnoreCase(snapshot.transactionType())) {
      // La comisión es parte de lo pagado (ADR-0032 D3): MELIN costó 31,562.38 + 91.52 MXN. Lo
      // pagado es el efectivo de la operación, el neto del comprobante si lo hay (ADR-0045 D2).
      BigDecimal newQuantity = entry.getTotalQuantity().add(quantity);
      BigDecimal newInvested = entry.getTotalInvested().add(settledCash);
      entry.setTotalQuantity(newQuantity);
      entry.setTotalInvested(newInvested);
      entry.setAveragePricePerUnit(
          newQuantity.compareTo(BigDecimal.ZERO) > 0
              ? newInvested.divide(newQuantity, 8, RoundingMode.HALF_UP)
              : BigDecimal.ZERO);
    } else if ("SELL".equalsIgnoreCase(snapshot.transactionType())) {
      if (entry.getTotalQuantity().compareTo(quantity) < 0) {
        entry.setTotalQuantity(BigDecimal.ZERO);
        entry.setTotalInvested(BigDecimal.ZERO);
        entry.setAveragePricePerUnit(BigDecimal.ZERO);
      } else {
        BigDecimal costBasisReduction = entry.getAveragePricePerUnit().multiply(quantity);
        BigDecimal newQuantity = entry.getTotalQuantity().subtract(quantity);
        BigDecimal newInvested = entry.getTotalInvested().subtract(costBasisReduction);
        entry.setTotalQuantity(newQuantity);
        if (newQuantity.compareTo(BigDecimal.ZERO) > 0) {
          entry.setTotalInvested(newInvested);
          entry.setAveragePricePerUnit(newInvested.divide(newQuantity, 8, RoundingMode.HALF_UP));
        } else {
          entry.setTotalInvested(BigDecimal.ZERO);
          entry.setAveragePricePerUnit(BigDecimal.ZERO);
        }
      }
    } else if ("TRANSFER".equalsIgnoreCase(snapshot.transactionType())) {
      applyTransfer(entry, command);
    }

    entry.setLastTransactionPrice(unitPrice);
    return converted;
  }

  /**
   * ADR-0053 D4: un dividendo no crea ni modifica la posición; se asocia a la del tenedor aunque
   * llegue en otra moneda (el de un valor del SIC se declara en dólares y la posición está en
   * pesos). Prefiere la posición con títulos y, entre ellas, la de la misma moneda. Sin ninguna
   * posición (vendió todo entre la ex-date y el pago) se conserva el alta anterior.
   */
  private Optional<PortfolioEntry> findDividendHolding(
      UUID userId, PortfolioTransactionCommand command) {
    String currency = CurrencyConverter.normalize(command.currency());
    List<PortfolioEntry> entries =
        command.portfolioId() != null
            ? portfolioEntryRepository.findByPortfolioIdAndAssetSymbol(
                command.portfolioId(), command.assetSymbol())
            : portfolioEntryRepository.findByUserIdAndAssetSymbol(userId, command.assetSymbol());
    Comparator<PortfolioEntry> holdsShares =
        Comparator.comparing(entry -> entry.getTotalQuantity().signum() > 0);
    Comparator<PortfolioEntry> sameCurrency =
        Comparator.comparing(
            entry -> CurrencyConverter.same(entry.getPositionCurrency(), currency));
    return entries.stream()
        .filter(entry -> entry.getTotalQuantity() != null)
        .max(
            holdsShares
                .thenComparing(sameCurrency)
                .thenComparing(PortfolioEntry::getTotalQuantity));
  }

  private PortfolioEntry getOrCreatePortfolioEntry(
      UUID userId, PortfolioTransactionCommand command) {
    String currency = CurrencyConverter.normalize(command.currency());
    if (command.portfolioId() != null) {
      return portfolioEntryRepository
          .findByPortfolioIdAndAssetSymbolAndPositionCurrency(
              command.portfolioId(), command.assetSymbol(), currency)
          .orElseGet(
              () ->
                  PortfolioEntry.builder()
                      .userId(userId)
                      .portfolioId(command.portfolioId())
                      .assetSymbol(command.assetSymbol())
                      .assetType(command.assetType())
                      .positionCurrency(currency)
                      .totalQuantity(BigDecimal.ZERO)
                      .totalInvested(BigDecimal.ZERO)
                      .averagePricePerUnit(BigDecimal.ZERO)
                      .build());
    }
    return portfolioEntryRepository
        .findByUserIdAndAssetSymbolAndPositionCurrency(userId, command.assetSymbol(), currency)
        .orElseGet(
            () ->
                PortfolioEntry.builder()
                    .userId(userId)
                    .assetSymbol(command.assetSymbol())
                    .assetType(command.assetType())
                    .positionCurrency(currency)
                    .totalQuantity(BigDecimal.ZERO)
                    .totalInvested(BigDecimal.ZERO)
                    .averagePricePerUnit(BigDecimal.ZERO)
                    .build());
  }

  private void updatePortfolioEntry(PortfolioEntry entry, PortfolioTransactionCommand command) {
    if ("BUY".equalsIgnoreCase(command.transactionType())) {
      BigDecimal newQuantity = entry.getTotalQuantity().add(command.quantity());
      BigDecimal newInvested = entry.getTotalInvested().add(command.totalValue());
      entry.setTotalQuantity(newQuantity);
      entry.setTotalInvested(newInvested);
      entry.setAveragePricePerUnit(newInvested.divide(newQuantity, 8, RoundingMode.HALF_UP));
    } else if ("SELL".equalsIgnoreCase(command.transactionType())) {
      if (entry.getTotalQuantity().compareTo(command.quantity()) < 0) {
        throw new InsufficientFundsException(
            "Cantidad insuficiente para vender", entry.getTotalQuantity());
      }
      BigDecimal costBasisReduction = entry.getAveragePricePerUnit().multiply(command.quantity());
      BigDecimal newQuantity = entry.getTotalQuantity().subtract(command.quantity());
      BigDecimal newInvested = entry.getTotalInvested().subtract(costBasisReduction);
      entry.setTotalQuantity(newQuantity);
      if (newQuantity.compareTo(BigDecimal.ZERO) > 0) {
        entry.setTotalInvested(newInvested);
        entry.setAveragePricePerUnit(newInvested.divide(newQuantity, 8, RoundingMode.HALF_UP));
      } else {
        entry.setTotalInvested(BigDecimal.ZERO);
        entry.setAveragePricePerUnit(BigDecimal.ZERO);
      }
    } else if ("TRANSFER".equalsIgnoreCase(command.transactionType())) {
      applyTransfer(entry, command);
    }

    BigDecimal price =
        currentPriceIn(
                entry.getPositionCurrency(),
                command.assetSymbol(),
                command.assetType(),
                entry.getMic(),
                () ->
                    transactionsOf(
                        entry.getUserId(), command.assetSymbol(), entry.getPositionCurrency()))
            .or(() -> Optional.ofNullable(command.pricePerUnit()))
            .or(() -> derivePersistedUnitPrice(entry))
            .orElseThrow(
                () ->
                    new RuntimeException(
                        "No se pudo obtener el precio actual del activo en updatePortfolioEntry()"));

    BigDecimal currentValue =
        entry.getTotalQuantity().multiply(price).setScale(2, RoundingMode.HALF_UP);

    BigDecimal totalProfitLoss =
        currentValue
            .subtract(entry.getTotalInvested() != null ? entry.getTotalInvested() : BigDecimal.ZERO)
            .setScale(2, RoundingMode.HALF_UP);

    entry.setLastTransactionPrice(command.pricePerUnit());
    entry.setCurrentValue(currentValue);
    entry.setTotalProfitLoss(totalProfitLoss);
    entry.setUpdatedAt(LocalDateTime.now());
  }

  private void applyTransfer(PortfolioEntry entry, PortfolioTransactionCommand command) {
    BigDecimal currentQuantity = entry.getTotalQuantity();
    BigDecimal newQuantity;
    BigDecimal currentInvested =
        entry.getTotalInvested() != null ? entry.getTotalInvested() : BigDecimal.ZERO;
    BigDecimal averagePrice =
        entry.getAveragePricePerUnit() != null ? entry.getAveragePricePerUnit() : BigDecimal.ZERO;

    if ("TRANSFER_OUT".equalsIgnoreCase(command.transferType())) {
      if (currentQuantity.compareTo(command.quantity()) < 0) {
        throw new InsufficientFundsException(
            "Cantidad insuficiente para transferir", currentQuantity);
      }
      newQuantity = currentQuantity.subtract(command.quantity());
      BigDecimal transferredCostBasis = averagePrice.multiply(command.quantity());
      BigDecimal newInvested = currentInvested.subtract(transferredCostBasis);
      if (newQuantity.compareTo(BigDecimal.ZERO) <= 0) {
        entry.setTotalInvested(BigDecimal.ZERO);
        entry.setAveragePricePerUnit(BigDecimal.ZERO);
      } else {
        entry.setTotalInvested(newInvested);
        entry.setAveragePricePerUnit(newInvested.divide(newQuantity, 8, RoundingMode.HALF_UP));
      }
    } else {
      newQuantity = currentQuantity.add(command.quantity());
      if (currentQuantity.compareTo(BigDecimal.ZERO) > 0
          && averagePrice.compareTo(BigDecimal.ZERO) > 0) {
        BigDecimal transferredCostBasis = averagePrice.multiply(command.quantity());
        BigDecimal newInvested = currentInvested.add(transferredCostBasis);
        entry.setTotalInvested(newInvested);
        entry.setAveragePricePerUnit(newInvested.divide(newQuantity, 8, RoundingMode.HALF_UP));
      }
    }

    entry.setTotalQuantity(newQuantity);
    if (newQuantity.compareTo(BigDecimal.ZERO) <= 0) {
      entry.setTotalInvested(BigDecimal.ZERO);
      entry.setAveragePricePerUnit(BigDecimal.ZERO);
    } else if (entry.getTotalInvested().compareTo(BigDecimal.ZERO) > 0
        && entry.getAveragePricePerUnit().compareTo(BigDecimal.ZERO) == 0) {
      entry.setAveragePricePerUnit(
          entry.getTotalInvested().divide(newQuantity, 8, RoundingMode.HALF_UP));
    }
  }

  private Optional<BigDecimal> derivePersistedUnitPrice(PortfolioEntry entry) {
    if (entry == null) {
      return Optional.empty();
    }
    if (entry.getTotalQuantity() != null
        && entry.getTotalQuantity().compareTo(BigDecimal.ZERO) > 0) {
      if (entry.getCurrentValue() != null) {
        return Optional.of(
            entry.getCurrentValue().divide(entry.getTotalQuantity(), 8, RoundingMode.HALF_UP));
      }
      if (entry.getLastTransactionPrice() != null) {
        return Optional.of(entry.getLastTransactionPrice());
      }
    }
    return Optional.ofNullable(entry.getLastTransactionPrice());
  }

  private Optional<CurrentAssetPriceResolver.QuotedPrice> resolveCurrentAssetPrice(
      String assetSymbol,
      String assetType,
      String mic,
      Supplier<List<PortfolioTransactionSnapshot>> transactions) {
    try {
      return currentAssetPriceResolver.currentQuote(assetSymbol, assetType, mic, transactions);
    } catch (RuntimeException ex) {
      log.warn(
          "No se pudo refrescar el precio actual de {} ({}). Se reutilizara el ultimo valor persistido si existe.",
          assetSymbol,
          assetType,
          ex);
      return Optional.empty();
    }
  }

  /**
   * Precio actual en {@code currency} (la de la posición o la base del desempeño), convertido con
   * el tipo de cambio de hoy si cotiza en otra moneda (ADR-0032 D4). Vacío si no hay precio o no
   * hay tipo de cambio para convertirlo: nunca se mezcla un precio en otra moneda.
   */
  private Optional<BigDecimal> currentPriceIn(
      String currency,
      String assetSymbol,
      String assetType,
      String mic,
      Supplier<List<PortfolioTransactionSnapshot>> transactions) {
    return resolveCurrentAssetPrice(assetSymbol, assetType, mic, transactions)
        .flatMap(quote -> currencyConverter.atToday(quote.amount(), quote.currency(), currency));
  }

  private List<PortfolioTransactionSnapshot> transactionsOf(
      UUID userId, String assetSymbol, String currency) {
    return ofPosition(
        transactionHistoryPort.getTransactionsByUser(userId), positionKey(assetSymbol, currency));
  }

  private static List<PortfolioTransactionSnapshot> ofPosition(
      List<PortfolioTransactionSnapshot> snapshots, String positionKey) {
    return snapshots.stream()
        .filter(snapshot -> positionKey.equals(positionKey(snapshot)))
        .toList();
  }

  private List<PortfolioTransactionSnapshot> filterSnapshotsByPortfolioScope(
      List<PortfolioTransactionSnapshot> snapshots, String portfolioId) {
    String normalizedScope = normalizePortfolioScope(portfolioId);
    if (normalizedScope == null) {
      return snapshots;
    }

    if (PORTFOLIO_TYPE_SCOPES.contains(normalizedScope)) {
      return snapshots.stream()
          .filter(snapshot -> normalizeScopeAssetType(snapshot.assetType()).equals(normalizedScope))
          .toList();
    }

    return snapshots.stream()
        .filter(snapshot -> snapshot.assetSymbol().equalsIgnoreCase(normalizedScope))
        .toList();
  }

  // Factor de split (ADR-0011): producto de los shareMultiplier de los splits del ticker
  // POSTERIORES
  // a la fecha de la operacion. 1 si no aplica. Detecta pre/post por fecha de operacion, no de
  // alta.
  private static BigDecimal applySplitToQuantity(BigDecimal quantity, BigDecimal splitFactor) {
    return SplitFactors.adjustQuantity(quantity, splitFactor);
  }

  private static BigDecimal applySplitToPrice(BigDecimal price, BigDecimal splitFactor) {
    return SplitFactors.adjustPrice(price, splitFactor, COST_SCALE);
  }

  // Lleva un importe de una operación a la moneda base del desempeño con el tipo de cambio del día
  // de
  // la operación (ADR-0032 D5). Sin tipo de cambio para esa fecha se toma sin convertir, como
  // antes.
  private BigDecimal toBase(BigDecimal amount, PortfolioTransactionSnapshot snapshot, String base) {
    BigDecimal value = normalizeAmount(amount);
    return currencyConverter
        .atTradeDate(value, snapshot.currency(), base, tradeDate(snapshot))
        .orElse(value);
  }

  private PerformanceAssetState stateOf(
      HoldingsPerformanceAccumulator accumulator, PortfolioTransactionSnapshot snapshot) {
    PerformanceAssetState state =
        accumulator.assetsBySymbol.computeIfAbsent(
            positionKey(snapshot),
            ignored ->
                new PerformanceAssetState(
                    snapshot.assetSymbol().toUpperCase(),
                    normalizeScopeAssetType(snapshot.assetType()),
                    CurrencyConverter.normalize(snapshot.currency())));
    if (snapshot.mic() != null) {
      state.mic = snapshot.mic();
    }
    return state;
  }

  private void applyPerformanceSnapshot(
      HoldingsPerformanceAccumulator accumulator,
      PerformanceAssetState assetState,
      PortfolioTransactionSnapshot snapshot,
      java.util.Map<
              String, List<com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData>>
          splitsBySymbol,
      String base) {
    // Ajuste por split (ADR-0011, Fase 1b): lleva la cantidad a terminos post-split por fecha de la
    // operacion; el precio unitario se divide para dejar price*qty invariante. El feed de precios
    // (adjusted=true) ya esta en terminos post-split, por eso solo la cantidad hay que ajustarla.
    List<com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData> splits =
        splitsBySymbol.computeIfAbsent(
            snapshot.assetSymbol(), s -> SplitFactors.splitsOf(stockSplitPort, s));
    BigDecimal splitFactor = SplitFactors.factorFor(splits, snapshot.transactionDate());
    BigDecimal quantity = applySplitToQuantity(normalizeAmount(snapshot.quantity()), splitFactor);
    BigDecimal rawUnitPrice =
        applySplitToPrice(normalizeAmount(snapshot.pricePerUnit()), splitFactor);
    BigDecimal unitPrice = toBase(rawUnitPrice, snapshot, base);
    // ADR-0045 D2: costo y lo recibido salen del efectivo de la operación, no de precio y comisión.
    BigDecimal settledCash = toBase(normalizeAmount(snapshot.settledCash()), snapshot, base);
    String transactionType = snapshot.transactionType().trim().toUpperCase();

    if ("BUY".equals(transactionType)) {
      assetState.holdings = assetState.holdings.add(quantity);
      assetState.openCostBasis = assetState.openCostBasis.add(settledCash);
      assetState.totalBoughtQuantity = assetState.totalBoughtQuantity.add(quantity);
      assetState.totalBuyCostBasis = assetState.totalBuyCostBasis.add(settledCash);
      assetState.lastKnownPrice = resolveKnownPrice(unitPrice, assetState.lastKnownPrice);
      return;
    }

    if ("SELL".equals(transactionType)) {
      if (assetState.holdings.compareTo(BigDecimal.ZERO) <= 0) {
        assetState.lastKnownPrice = resolveKnownPrice(unitPrice, assetState.lastKnownPrice);
        return;
      }

      BigDecimal amountSold = min(quantity, assetState.holdings);
      BigDecimal averageBuyCost =
          calculateAverageBuyCost(assetState.totalBoughtQuantity, assetState.totalBuyCostBasis);
      BigDecimal realizedProfit = settledCash.subtract(averageBuyCost.multiply(amountSold));

      accumulator.realizedProfit = accumulator.realizedProfit.add(realizedProfit);
      assetState.holdings = assetState.holdings.subtract(amountSold);
      assetState.openCostBasis =
          clampToZero(assetState.openCostBasis.subtract(averageBuyCost.multiply(amountSold)));
      assetState.lastKnownPrice = resolveKnownPrice(unitPrice, assetState.lastKnownPrice);

      if (assetState.holdings.compareTo(BigDecimal.ZERO) == 0) {
        assetState.openCostBasis = BigDecimal.ZERO;
      }
      return;
    }

    if ("TRANSFER".equals(transactionType)) {
      applyTransferToPerformanceState(assetState, snapshot.transferType(), quantity, unitPrice);
      return;
    }

    if ("DIVIDEND".equals(transactionType)) {
      // ADR-0014 F4: el income del dividendo entra al Total Return en NETO (bruto - retencion).
      // ADR-0045 F3: ese neto ya viene resuelto por el ledger (neto del comprobante si lo hay).
      accumulator.dividendIncome = accumulator.dividendIncome.add(settledCash.max(BigDecimal.ZERO));
      return;
    }

    assetState.lastKnownPrice = resolveKnownPrice(unitPrice, assetState.lastKnownPrice);
  }

  private void applyTransferToPerformanceState(
      PerformanceAssetState assetState,
      String transferType,
      BigDecimal quantity,
      BigDecimal unitPrice) {
    BigDecimal averageBuyCost =
        calculateAverageBuyCost(assetState.totalBoughtQuantity, assetState.totalBuyCostBasis);

    if ("TRANSFER_OUT".equalsIgnoreCase(transferType)) {
      BigDecimal amountTransferred = min(quantity, assetState.holdings);
      assetState.holdings = assetState.holdings.subtract(amountTransferred);
      assetState.openCostBasis =
          clampToZero(
              assetState.openCostBasis.subtract(averageBuyCost.multiply(amountTransferred)));
      if (assetState.holdings.compareTo(BigDecimal.ZERO) == 0) {
        assetState.openCostBasis = BigDecimal.ZERO;
      }
    } else {
      BigDecimal transferCost = resolveKnownPrice(unitPrice, averageBuyCost).multiply(quantity);
      assetState.holdings = assetState.holdings.add(quantity);
      assetState.openCostBasis = assetState.openCostBasis.add(transferCost);
    }

    assetState.lastKnownPrice = resolveKnownPrice(unitPrice, assetState.lastKnownPrice);
  }

  private BigDecimal calculateMarkedValue(
      Map<String, PerformanceAssetState> assetsBySymbol,
      List<PortfolioTransactionSnapshot> snapshots,
      boolean useCurrentQuotes,
      String base) {
    BigDecimal total =
        assetsBySymbol.values().stream()
            .map(
                assetState -> {
                  BigDecimal referencePrice =
                      useCurrentQuotes
                          ? currentPriceIn(
                                  base,
                                  assetState.assetSymbol,
                                  assetState.assetType,
                                  assetState.mic,
                                  () ->
                                      ofPosition(
                                          snapshots,
                                          positionKey(assetState.assetSymbol, assetState.currency)))
                              .orElse(assetState.lastKnownPrice)
                          : assetState.lastKnownPrice;
                  return assetState.holdings.multiply(normalizeAmount(referencePrice));
                })
            .reduce(BigDecimal.ZERO, BigDecimal::add);

    return scaleCurrency(total);
  }

  private List<PortfolioHoldingsPerformanceResponse.SeriesPoint> buildHoldingsSeries(
      List<PortfolioTransactionSnapshot> snapshots,
      Map<String, PerformanceAssetState> assetsBySymbol,
      String period,
      String base) {
    Optional<List<PortfolioHoldingsPerformanceResponse.SeriesPoint>> historicalSeries =
        buildHistoricalCryptoSeries(snapshots, period, base);

    if (historicalSeries.isPresent()) {
      return historicalSeries.orElseThrow();
    }

    return buildSnapshotSeries(snapshots, assetsBySymbol, base);
  }

  private List<PortfolioHoldingsPerformanceResponse.SeriesPoint> buildSnapshotSeries(
      List<PortfolioTransactionSnapshot> snapshots,
      Map<String, PerformanceAssetState> assetsBySymbol,
      String base) {
    HoldingsPerformanceAccumulator runningAccumulator = new HoldingsPerformanceAccumulator();
    List<PortfolioHoldingsPerformanceResponse.SeriesPoint> series = new ArrayList<>();
    java.util.Map<String, List<com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData>>
        splitsBySymbol = new java.util.HashMap<>();

    for (PortfolioTransactionSnapshot snapshot : snapshots) {
      PerformanceAssetState assetState = stateOf(runningAccumulator, snapshot);
      applyPerformanceSnapshot(runningAccumulator, assetState, snapshot, splitsBySymbol, base);
      addOrReplaceSeriesPoint(
          series,
          snapshot.transactionDate().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
          calculateMarkedValue(runningAccumulator.assetsBySymbol, snapshots, false, base));
    }

    BigDecimal currentValue = calculateMarkedValue(assetsBySymbol, snapshots, true, base);
    addOrReplaceSeriesPoint(series, now(), currentValue);
    return series;
  }

  // La serie histórica de cripto está en dólares; se lleva a la base con el tipo de cambio de hoy,
  // como hasta ahora (la conversión día por día es ADR-0032 D7).
  private Optional<List<PortfolioHoldingsPerformanceResponse.SeriesPoint>>
      buildHistoricalCryptoSeries(
          List<PortfolioTransactionSnapshot> snapshots, String period, String base) {
    if (CurrencyConverter.same(base, CurrencyConverter.USD)) {
      return buildHistoricalCryptoSeries(snapshots, period);
    }
    Optional<BigDecimal> rate =
        currencyConverter.atToday(BigDecimal.ONE, CurrencyConverter.USD, base);
    if (rate.isEmpty()) {
      return Optional.empty();
    }
    return buildHistoricalCryptoSeries(snapshots, period)
        .map(
            points ->
                points.stream()
                    .map(
                        p ->
                            new PortfolioHoldingsPerformanceResponse.SeriesPoint(
                                p.time(), scaleCurrency(p.value().multiply(rate.get()))))
                    .toList());
  }

  private Optional<List<PortfolioHoldingsPerformanceResponse.SeriesPoint>>
      buildHistoricalCryptoSeries(List<PortfolioTransactionSnapshot> snapshots, String period) {
    boolean allCrypto =
        snapshots.stream()
            .allMatch(
                snapshot ->
                    "CRYPTO".equalsIgnoreCase(normalizeScopeAssetType(snapshot.assetType())));
    if (!allCrypto) {
      return Optional.empty();
    }

    Instant fromInclusive = snapshots.getFirst().transactionDate().toInstant();
    Instant toInclusive = now().toInstant(ZoneOffset.UTC);
    Integer historicalDays = resolveHistoricalPeriodDays(period);
    Instant historicalPeriodStart =
        historicalDays == null
            ? fromInclusive
            : toInclusive.minusSeconds((long) historicalDays * 24L * 60L * 60L);

    Map<String, List<PortfolioTransactionSnapshot>> snapshotsBySymbol =
        snapshots.stream()
            .collect(
                Collectors.groupingBy(
                    snapshot -> snapshot.assetSymbol().toUpperCase(),
                    LinkedHashMap::new,
                    Collectors.toList()));

    Map<String, List<CryptoHistoricalPricePoint>> historicalPointsBySymbol = new LinkedHashMap<>();
    List<Instant> timeline = new ArrayList<>();

    for (Map.Entry<String, List<PortfolioTransactionSnapshot>> entry :
        snapshotsBySymbol.entrySet()) {
      String assetSymbol = entry.getKey();
      String assetId =
          Optional.ofNullable(assetCatalogQueryPort.findAssetIdBySymbol(assetSymbol))
              .orElse(Optional.empty())
              .orElse(null);

      if (assetId == null) {
        log.info(
            "No se encontro assetId de CoinGecko para {}. Se usara la serie por snapshots.",
            assetSymbol);
        return Optional.empty();
      }

      try {
        var historicalSeries =
            (historicalDays == null
                    ? cryptoHistoricalPricePort.getHistoricalUsdPrices(
                        assetId, fromInclusive, toInclusive)
                    : cryptoHistoricalPricePort.getHistoricalUsdPrices(assetId, historicalDays))
                .blockOptional()
                .orElse(null);

        if (historicalSeries == null || historicalSeries.points().isEmpty()) {
          log.info(
              "CoinGecko no devolvio historico para {} ({}). Se usara la serie por snapshots.",
              assetSymbol,
              assetId);
          return Optional.empty();
        }

        historicalPointsBySymbol.put(assetSymbol, historicalSeries.points());
        historicalSeries.points().stream()
            .map(CryptoHistoricalPricePoint::timestamp)
            .forEach(timeline::add);
      } catch (RuntimeException ex) {
        log.warn(
            "No se pudo obtener historico CoinGecko para {}. Se usara la serie por snapshots.",
            assetSymbol,
            ex);
        return Optional.empty();
      }
    }

    snapshots.stream()
        .map(PortfolioTransactionSnapshot::transactionDate)
        .map(dateTime -> dateTime.toInstant())
        .filter(transactionInstant -> !transactionInstant.isBefore(historicalPeriodStart))
        .forEach(timeline::add);
    timeline.add(toInclusive);

    List<Instant> orderedTimeline = timeline.stream().distinct().sorted().toList();
    List<PortfolioHoldingsPerformanceResponse.SeriesPoint> series = new ArrayList<>();

    snapshotsBySymbol.forEach(
        (assetSymbol, assetSnapshots) ->
            assetSnapshots.sort(
                Comparator.comparing(PortfolioTransactionSnapshot::transactionDate)));

    for (Instant instant : orderedTimeline) {
      BigDecimal totalValue = BigDecimal.ZERO;

      for (Map.Entry<String, List<PortfolioTransactionSnapshot>> assetEntry :
          snapshotsBySymbol.entrySet()) {
        BigDecimal holdings = calculateHoldingsAtInstant(assetEntry.getValue(), instant);
        if (holdings.compareTo(BigDecimal.ZERO) <= 0) {
          continue;
        }

        BigDecimal price =
            instant.equals(toInclusive)
                ? currentPriceIn(
                        CurrencyConverter.USD, assetEntry.getKey(), "CRYPTO", null, List::of)
                    .or(
                        () ->
                            resolveHistoricalPriceAtInstant(
                                historicalPointsBySymbol.get(assetEntry.getKey()), instant))
                    .orElse(BigDecimal.ZERO)
                : resolveHistoricalPriceAtInstant(
                        historicalPointsBySymbol.get(assetEntry.getKey()), instant)
                    .orElse(BigDecimal.ZERO);

        totalValue = totalValue.add(holdings.multiply(price));
      }

      addOrReplaceSeriesPoint(series, LocalDateTime.ofInstant(instant, ZoneOffset.UTC), totalValue);
    }

    return Optional.of(series);
  }

  private BigDecimal calculateHoldingsAtInstant(
      List<PortfolioTransactionSnapshot> snapshots, Instant instant) {
    BigDecimal holdings = BigDecimal.ZERO;

    for (PortfolioTransactionSnapshot snapshot : snapshots) {
      Instant transactionInstant = snapshot.transactionDate().toInstant();
      if (transactionInstant.isAfter(instant)) {
        break;
      }

      BigDecimal quantity = normalizeAmount(snapshot.quantity());
      String transactionType = snapshot.transactionType().trim().toUpperCase();

      if ("BUY".equals(transactionType)) {
        holdings = holdings.add(quantity);
      } else if ("SELL".equals(transactionType)) {
        holdings = clampToZero(holdings.subtract(quantity));
      } else if ("TRANSFER".equals(transactionType)) {
        if ("TRANSFER_OUT".equalsIgnoreCase(snapshot.transferType())) {
          holdings = clampToZero(holdings.subtract(quantity));
        } else {
          holdings = holdings.add(quantity);
        }
      }
    }

    return holdings;
  }

  private Optional<BigDecimal> resolveHistoricalPriceAtInstant(
      List<CryptoHistoricalPricePoint> points, Instant instant) {
    if (points == null || points.isEmpty()) {
      return Optional.empty();
    }

    CryptoHistoricalPricePoint selected = null;
    for (CryptoHistoricalPricePoint point : points) {
      if (point.timestamp().isAfter(instant)) {
        break;
      }
      selected = point;
    }

    if (selected == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(selected.priceUsd());
  }

  private BigDecimal calculateUnrealizedProfit(
      Map<String, PerformanceAssetState> assetsBySymbol, BigDecimal currentValue) {
    BigDecimal totalAverageCostOfHoldings =
        assetsBySymbol.values().stream()
            .map(
                assetState ->
                    calculateAverageBuyCost(
                            assetState.totalBoughtQuantity, assetState.totalBuyCostBasis)
                        .multiply(assetState.holdings))
            .reduce(BigDecimal.ZERO, BigDecimal::add);

    return scaleCurrency(currentValue.subtract(totalAverageCostOfHoldings));
  }

  private void addOrReplaceSeriesPoint(
      List<PortfolioHoldingsPerformanceResponse.SeriesPoint> series,
      LocalDateTime dateTime,
      BigDecimal value) {
    long unixTimestamp = dateTime.toEpochSecond(ZoneOffset.UTC);
    PortfolioHoldingsPerformanceResponse.SeriesPoint point =
        new PortfolioHoldingsPerformanceResponse.SeriesPoint(unixTimestamp, scaleCurrency(value));

    if (!series.isEmpty() && series.get(series.size() - 1).time() == unixTimestamp) {
      series.set(series.size() - 1, point);
      return;
    }

    series.add(point);
  }

  private BigDecimal calculateAverageBuyCost(BigDecimal holdings, BigDecimal openCostBasis) {
    if (holdings.compareTo(BigDecimal.ZERO) <= 0) {
      return BigDecimal.ZERO;
    }
    return openCostBasis.divide(holdings, COST_SCALE, RoundingMode.HALF_UP);
  }

  private BigDecimal scaleCurrency(BigDecimal amount) {
    return normalizeAmount(amount).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
  }

  private BigDecimal clampToZero(BigDecimal amount) {
    BigDecimal normalized = normalizeAmount(amount);
    return normalized.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : normalized;
  }

  private BigDecimal resolveKnownPrice(BigDecimal preferredPrice, BigDecimal fallbackPrice) {
    BigDecimal normalizedPreferred = normalizeAmount(preferredPrice);
    if (normalizedPreferred.compareTo(BigDecimal.ZERO) > 0) {
      return normalizedPreferred;
    }
    return normalizeAmount(fallbackPrice);
  }

  private BigDecimal normalizeAmount(BigDecimal amount) {
    return amount != null ? amount : BigDecimal.ZERO;
  }

  private BigDecimal min(BigDecimal left, BigDecimal right) {
    return left.compareTo(right) <= 0 ? left : right;
  }

  private String normalizePortfolioScope(String portfolioId) {
    if (portfolioId == null || portfolioId.isBlank()) {
      return null;
    }

    String normalized = portfolioId.trim().toUpperCase();
    if ("OVERVIEW".equals(normalized) || "ALL".equals(normalized) || "DEFAULT".equals(normalized)) {
      return null;
    }
    if ("STOCKS".equals(normalized)) {
      return "STOCK";
    }
    if ("ETFS".equals(normalized)) {
      return "ETF";
    }
    return normalized;
  }

  private List<PortfolioHoldingsPerformanceResponse.SeriesPoint> filterSeriesByPeriod(
      List<PortfolioHoldingsPerformanceResponse.SeriesPoint> series, String period) {
    if (series.isEmpty()) {
      return series;
    }

    String normalizedPeriod = normalizeSeriesPeriod(period);
    if ("ALL".equals(normalizedPeriod) || normalizedPeriod.isBlank()) {
      return List.copyOf(series);
    }

    LocalDateTime cutoff =
        switch (normalizedPeriod) {
          case "24H" -> now().minusHours(24);
          case "7D" -> now().minusDays(7);
          case "30D" -> now().minusDays(30);
          case "90D" -> now().minusDays(90);
          default -> null;
        };

    if (cutoff == null) {
      return List.copyOf(series);
    }

    long cutoffEpoch = cutoff.toEpochSecond(ZoneOffset.UTC);
    List<PortfolioHoldingsPerformanceResponse.SeriesPoint> filtered =
        series.stream().filter(point -> point.time() >= cutoffEpoch).toList();

    if (filtered.isEmpty()) {
      return List.of(series.getLast());
    }

    return filtered;
  }

  private Integer resolveHistoricalPeriodDays(String period) {
    String normalizedPeriod = normalizeSeriesPeriod(period);
    return switch (normalizedPeriod) {
      case "24H" -> 1;
      case "7D" -> 7;
      case "30D" -> 30;
      case "90D" -> 90;
      default -> null;
    };
  }

  private String normalizeSeriesPeriod(String period) {
    if (period == null) {
      return "ALL";
    }
    String normalized = period.trim().toUpperCase();
    return normalized.isBlank() ? "ALL" : normalized;
  }

  private BigDecimal calculateAllTimeProfitPercent(BigDecimal allTimeProfit, BigDecimal costBasis) {
    if (costBasis.compareTo(BigDecimal.ZERO) <= 0) {
      return scaleCurrency(BigDecimal.ZERO);
    }

    return allTimeProfit
        .multiply(new BigDecimal("100"))
        .divide(costBasis, MONEY_SCALE, RoundingMode.HALF_UP);
  }

  private String normalizeScopeAssetType(String assetType) {
    if (assetType == null) {
      return "";
    }
    String normalized = assetType.trim().toUpperCase();
    if ("STOCKS".equals(normalized)) {
      return "STOCK";
    }
    if ("ETFS".equals(normalized)) {
      return "ETF";
    }
    return normalized;
  }

  private static final class HoldingsPerformanceAccumulator {
    private final Map<String, PerformanceAssetState> assetsBySymbol = new LinkedHashMap<>();
    private BigDecimal realizedProfit = BigDecimal.ZERO;
    private BigDecimal dividendIncome = BigDecimal.ZERO;
  }

  private static final class PerformanceAssetState {
    private final String assetSymbol;
    private final String assetType;
    private final String currency;
    private String mic;
    private BigDecimal holdings = BigDecimal.ZERO;
    private BigDecimal openCostBasis = BigDecimal.ZERO;
    private BigDecimal totalBoughtQuantity = BigDecimal.ZERO;
    private BigDecimal totalBuyCostBasis = BigDecimal.ZERO;
    private BigDecimal lastKnownPrice = BigDecimal.ZERO;

    private PerformanceAssetState(String assetSymbol, String assetType, String currency) {
      this.assetSymbol = assetSymbol;
      this.assetType = assetType;
      this.currency = currency;
    }
  }
}
