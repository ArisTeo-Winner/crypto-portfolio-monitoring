package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort.ListingStatus;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarQueryPort;
import com.mx.cryptomonitor.portfolio.application.dto.response.MoneyPresentation;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioBreakdownItem;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioEntryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioEntryResponse.MarketSessionView;
import com.mx.cryptomonitor.portfolio.application.mapper.PortfolioEntryMapper;
import com.mx.cryptomonitor.portfolio.application.service.MoneyPresentationConverter.PresentationContext;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioService.ConvertedCost;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;

import lombok.extern.slf4j.Slf4j;

/**
 * Ensambla las respuestas de {@code /me/portfolio} en la moneda de presentacion del usuario
 * (ADR-0010): mapea la proyeccion base (USD) y convierte solo los importes monetarios; la cantidad
 * no es dinero y queda intacta; los porcentajes no se calculan aqui. La tasa se resuelve una sola
 * vez.
 *
 * <p>Agrega el estado en plaza de cada valor (ADR-0040 F1) en una sola consulta al catalogo, para
 * que una posicion dada de baja se muestre como tal en vez de conservar su valor en silencio.
 */
@Service
@Slf4j
public class PortfolioEntryPresentationService {

  private static final ListingStatus ACTIVE = new ListingStatus("ACTIVE", null);
  private static final Set<String> EXCHANGE_TRADED = Set.of("STOCK", "ETF");
  private static final int MONEY_SCALE = 2;

  private final PortfolioEntryMapper portfolioEntryMapper;
  private final MoneyPresentationConverter moneyPresentationConverter;
  private final AssetCatalogQueryPort assetCatalogQueryPort;
  private final MarketCalendarQueryPort marketCalendarQueryPort;
  private final PortfolioService portfolioService;
  private final CurrencyConverter currencyConverter;

  /** Sin ledger ni tipo de cambio por fecha: el costo se convierte con el tipo de cambio de hoy. */
  public PortfolioEntryPresentationService(
      PortfolioEntryMapper portfolioEntryMapper,
      MoneyPresentationConverter moneyPresentationConverter,
      AssetCatalogQueryPort assetCatalogQueryPort,
      MarketCalendarQueryPort marketCalendarQueryPort) {
    this(
        portfolioEntryMapper,
        moneyPresentationConverter,
        assetCatalogQueryPort,
        marketCalendarQueryPort,
        null,
        null);
  }

  @Autowired
  public PortfolioEntryPresentationService(
      PortfolioEntryMapper portfolioEntryMapper,
      MoneyPresentationConverter moneyPresentationConverter,
      AssetCatalogQueryPort assetCatalogQueryPort,
      MarketCalendarQueryPort marketCalendarQueryPort,
      PortfolioService portfolioService,
      CurrencyConverter currencyConverter) {
    this.portfolioEntryMapper = portfolioEntryMapper;
    this.moneyPresentationConverter = moneyPresentationConverter;
    this.assetCatalogQueryPort = assetCatalogQueryPort;
    this.marketCalendarQueryPort = marketCalendarQueryPort;
    this.portfolioService = portfolioService;
    this.currencyConverter = currencyConverter;
  }

  public List<PortfolioEntryResponse> present(
      List<PortfolioEntry> entries, PresentationCurrency target) {
    PresentationContext context = moneyPresentationConverter.resolve(target);
    MoneyPresentation envelope = moneyPresentationConverter.toEnvelope(context);
    Map<String, ListingStatus> statuses =
        assetCatalogQueryPort.findListingStatusBySymbols(
            entries.stream().map(PortfolioEntry::getAssetSymbol).toList());
    Map<String, Optional<MarketSessionView>> sessions = new HashMap<>();
    Map<UUID, ConvertedCost> costs = costsIn(entries, context);
    return entries.stream()
        .map(entry -> toDisplayResponse(entry, context, envelope, statuses, sessions, costs))
        .toList();
  }

  /**
   * Vista consolidada Overview (ADR-0052 R7 / FDR-04 / I3): una fila por instrumento agregando los
   * portafolios incluidos, con costo promedio ponderado y desglose {@code portfolios[]}.
   */
  public List<PortfolioEntryResponse> presentOverview(
      List<PortfolioEntry> entries, PresentationCurrency target) {
    if (entries.isEmpty()) {
      return List.of();
    }
    List<PortfolioEntryResponse> presented = present(entries, target);
    Map<String, List<Integer>> indexBySymbol = new LinkedHashMap<>();
    for (int i = 0; i < entries.size(); i++) {
      String symbol = entries.get(i).getAssetSymbol().toUpperCase(Locale.ROOT);
      indexBySymbol.computeIfAbsent(symbol, k -> new ArrayList<>()).add(i);
    }
    List<PortfolioEntryResponse> aggregated = new ArrayList<>();
    for (List<Integer> indices : indexBySymbol.values()) {
      aggregated.add(aggregateSymbolEntries(entries, presented, indices));
    }
    aggregated.sort(
        Comparator.comparing(
                PortfolioEntryResponse::currentValue, Comparator.nullsLast(BigDecimal::compareTo))
            .reversed()
            .thenComparing(PortfolioEntryResponse::assetSymbol));
    return aggregated;
  }

  private PortfolioEntryResponse aggregateSymbolEntries(
      List<PortfolioEntry> rawEntries,
      List<PortfolioEntryResponse> presented,
      List<Integer> indices) {
    PortfolioEntryResponse first = presented.get(indices.getFirst());
    BigDecimal totalQty = BigDecimal.ZERO;
    BigDecimal totalInvested = BigDecimal.ZERO;
    BigDecimal totalCurrentValue = BigDecimal.ZERO;
    BigDecimal totalPnl = BigDecimal.ZERO;
    Map<UUID, BigDecimal[]> byPortfolio = new LinkedHashMap<>();

    for (int idx : indices) {
      PortfolioEntry raw = rawEntries.get(idx);
      PortfolioEntryResponse row = presented.get(idx);
      BigDecimal qty = row.totalQuantity() != null ? row.totalQuantity() : BigDecimal.ZERO;
      BigDecimal inv = row.totalInvested() != null ? row.totalInvested() : BigDecimal.ZERO;
      BigDecimal val = row.currentValue() != null ? row.currentValue() : BigDecimal.ZERO;
      BigDecimal pnl = row.totalProfitLoss() != null ? row.totalProfitLoss() : BigDecimal.ZERO;
      totalQty = totalQty.add(qty);
      totalInvested = totalInvested.add(inv);
      totalCurrentValue = totalCurrentValue.add(val);
      totalPnl = totalPnl.add(pnl);
      if (raw.getPortfolioId() != null) {
        byPortfolio.merge(
            raw.getPortfolioId(),
            new BigDecimal[] {qty, val},
            (a, b) -> new BigDecimal[] {a[0].add(b[0]), a[1].add(b[1])});
      }
    }

    BigDecimal avgCost =
        totalQty.compareTo(BigDecimal.ZERO) > 0
            ? totalInvested.divide(totalQty, 8, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;
    List<PortfolioBreakdownItem> breakdown =
        byPortfolio.entrySet().stream()
            .map(
                e ->
                    new PortfolioBreakdownItem(
                        e.getKey(),
                        e.getValue()[0].stripTrailingZeros().toPlainString(),
                        money(e.getValue()[1]).toPlainString()))
            .toList();

    return new PortfolioEntryResponse(
        first.portfolioEntryId(),
        first.userId(),
        first.assetSymbol(),
        first.assetType(),
        totalQty,
        money(totalInvested),
        avgCost,
        first.lastTransactionPrice(),
        money(totalCurrentValue),
        money(totalPnl),
        first.lastUpdated(),
        first.createdAt(),
        first.updatedAt(),
        first.presentation(),
        first.marketStatus(),
        first.delistedOn(),
        first.marketSession(),
        breakdown);
  }

  public PortfolioEntryResponse present(PortfolioEntry entry, PresentationCurrency target) {
    PresentationContext context = moneyPresentationConverter.resolve(target);
    Map<String, ListingStatus> statuses =
        assetCatalogQueryPort.findListingStatusBySymbols(List.of(entry.getAssetSymbol()));
    return toDisplayResponse(
        entry,
        context,
        moneyPresentationConverter.toEnvelope(context),
        statuses,
        new HashMap<>(),
        costsIn(List.of(entry), context));
  }

  // Todas las posiciones de una respuesta son del mismo usuario: una sola lectura del ledger.
  private Map<UUID, ConvertedCost> costsIn(
      List<PortfolioEntry> entries, PresentationContext context) {
    if (portfolioService == null || entries.isEmpty() || entries.getFirst().getUserId() == null) {
      return Map.of();
    }
    try {
      return portfolioService.costIn(
          entries.getFirst().getUserId(), entries, context.currency().name());
    } catch (RuntimeException ex) {
      log.warn(
          "No se pudo convertir el costo con el tipo de cambio de cada compra; se usa el de hoy: {}",
          ex.getMessage());
      return Map.of();
    }
  }

  private PortfolioEntryResponse toDisplayResponse(
      PortfolioEntry entry,
      PresentationContext context,
      MoneyPresentation envelope,
      Map<String, ListingStatus> statuses,
      Map<String, Optional<MarketSessionView>> sessions,
      Map<UUID, ConvertedCost> costs) {
    PortfolioEntryResponse base = portfolioEntryMapper.toResponse(entry);
    ListingStatus listing = statusOf(base.assetSymbol(), statuses);
    DisplayAmounts amounts = displayAmounts(entry, base, context, costs);
    return new PortfolioEntryResponse(
        base.portfolioEntryId(),
        base.userId(),
        base.assetSymbol(),
        base.assetType(),
        base.totalQuantity(),
        amounts.totalInvested(),
        amounts.averagePricePerUnit(),
        amounts.lastTransactionPrice(),
        amounts.currentValue(),
        amounts.totalProfitLoss(),
        base.lastUpdated(),
        base.createdAt(),
        base.updatedAt(),
        envelope,
        listing.marketStatus(),
        listing.delistedOn(),
        sessionOf(entry, sessions).orElse(null));
  }

  private record DisplayAmounts(
      BigDecimal totalInvested,
      BigDecimal averagePricePerUnit,
      BigDecimal lastTransactionPrice,
      BigDecimal currentValue,
      BigDecimal totalProfitLoss) {}

  /**
   * Importes de la fila en la moneda pedida (ADR-0032 D5).
   *
   * <ul>
   *   <li>Posición en la moneda pedida: sin conversión. MELIN en pesos muestra su costo de
   *       31,653.90 MXN, el del estado de cuenta.
   *   <li>Posición en otra moneda: lo pagado con el tipo de cambio del día de cada compra (del
   *       ledger); el valor con el de hoy; el P&L es la diferencia.
   * </ul>
   */
  private DisplayAmounts displayAmounts(
      PortfolioEntry entry,
      PortfolioEntryResponse base,
      PresentationContext context,
      Map<UUID, ConvertedCost> costs) {
    String target = context.currency().name();
    String own = CurrencyConverter.normalize(entry.getPositionCurrency());
    if (own.equals(target)) {
      return new DisplayAmounts(
          base.totalInvested(),
          base.averagePricePerUnit(),
          base.lastTransactionPrice(),
          base.currentValue(),
          base.totalProfitLoss());
    }
    Optional<BigDecimal> value = atToday(base.currentValue(), own, context);
    if (base.currentValue() != null && value.isEmpty()) {
      log.warn(
          "Sin tipo de cambio {}/{}: {} se muestra en su moneda.",
          own,
          target,
          entry.getAssetSymbol());
      return new DisplayAmounts(
          base.totalInvested(),
          base.averagePricePerUnit(),
          base.lastTransactionPrice(),
          base.currentValue(),
          base.totalProfitLoss());
    }
    ConvertedCost cost = costs.get(entry.getPortfolioEntryId());
    BigDecimal invested =
        cost != null
            ? cost.totalInvested()
            : atToday(base.totalInvested(), own, context).orElse(base.totalInvested());
    BigDecimal average =
        cost != null
            ? cost.averagePricePerUnit()
            : atToday(base.averagePricePerUnit(), own, context).orElse(base.averagePricePerUnit());
    BigDecimal last =
        cost != null
            ? cost.lastTransactionPrice()
            : atToday(base.lastTransactionPrice(), own, context)
                .orElse(base.lastTransactionPrice());
    BigDecimal currentValue = value.map(PortfolioEntryPresentationService::money).orElse(null);
    BigDecimal profitLoss =
        currentValue == null || invested == null ? null : money(currentValue.subtract(invested));
    return new DisplayAmounts(
        money(invested), money(average), money(last), currentValue, profitLoss);
  }

  // Dólares a la moneda del contexto: con la tasa del envelope, la misma que ve el usuario.
  private Optional<BigDecimal> atToday(BigDecimal amount, String own, PresentationContext context) {
    if (amount == null) {
      return Optional.empty();
    }
    if (CurrencyConverter.USD.equals(own)) {
      return Optional.of(moneyPresentationConverter.toDisplay(amount, context));
    }
    return currencyConverter == null
        ? Optional.empty()
        : currencyConverter.atToday(amount, own, context.currency().name());
  }

  private static BigDecimal money(BigDecimal amount) {
    return amount == null ? null : amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
  }

  /**
   * Sesión del mercado del listado (ADR-0040 F4). Se calcula una vez por bolsa y moneda en cada
   * respuesta: todas las posiciones de EUA comparten la misma.
   */
  private Optional<MarketSessionView> sessionOf(
      PortfolioEntry entry, Map<String, Optional<MarketSessionView>> sessions) {
    if (!EXCHANGE_TRADED.contains(String.valueOf(entry.getAssetType()).toUpperCase(Locale.ROOT))) {
      return Optional.empty();
    }
    String mic = entry.getMic();
    String quoteCurrency = entry.getQuoteCurrency();
    if (mic == null && quoteCurrency == null) {
      return Optional.empty();
    }
    return sessions.computeIfAbsent(
        mic + "|" + quoteCurrency,
        key ->
            marketCalendarQueryPort
                .sessionFor(mic, quoteCurrency)
                .map(
                    s ->
                        new MarketSessionView(
                            s.market(),
                            s.phase(),
                            s.reasonCode(),
                            s.open(),
                            s.nextChangeAt(),
                            s.nextChangeType())));
  }

  // Un simbolo fuera del catalogo se presenta como vigente: es el estado por defecto de la columna.
  private static ListingStatus statusOf(String symbol, Map<String, ListingStatus> statuses) {
    if (symbol == null || statuses == null) {
      return ACTIVE;
    }
    ListingStatus status = statuses.get(symbol.trim().toUpperCase(Locale.ROOT));
    return status == null || status.marketStatus() == null ? ACTIVE : status;
  }
}
