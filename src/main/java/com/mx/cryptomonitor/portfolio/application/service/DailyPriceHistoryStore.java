package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider;
import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider.DailyClose;
import com.mx.cryptomonitor.portfolio.application.port.out.PriceHistoryCachePort;
import com.mx.cryptomonitor.portfolio.application.service.DailyPriceStoreWriter.HeadOutcome;
import com.mx.cryptomonitor.portfolio.application.service.DailyPriceStoreWriter.SourcedClose;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceBarEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageId;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;
import com.mx.cryptomonitor.portfolio.domain.repository.DailyPriceBarRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.DailyPriceCoverageRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Almacén permanente de cierres diarios (ADR-0034 rev. 2) para EUA y la BMV. Un día ya terminado se
 * descarga una sola vez; la gráfica lee de Postgres. Fines de semana y festivos no llaman a nadie.
 * Se guarda lo que manda el proveedor y los días sin sesión se excluyen al servir la serie
 * (ADR-0042 D6), así una corrección del calendario se ve sin borrar ni volver a descargar nada.
 */
@Service
@ConditionalOnProperty(
    name = "portfolio.price-history.store.enabled",
    havingValue = "true",
    matchIfMissing = true)
@Slf4j
public class DailyPriceHistoryStore {

  private static final Duration LOCK_TTL = Duration.ofSeconds(30);
  private static final int PRICE_SCALE = 8;
  private static final String USD = "USD";
  private static final String MXN = "MXN";
  // D6 rev. 3: una primera barra hasta 7 días después del inicio pedido cuenta como alcanzarlo
  // (inicio en fin de semana o en una racha de festivos, como Semana Santa en la BMV).
  private static final int HEAD_TOLERANCE_DAYS = 7;

  private final DailyPriceBarRepository bars;
  private final DailyPriceCoverageRepository coverages;
  private final DailyPriceStoreWriter writer;
  private final List<DailyCloseProvider> providers;
  private final TradingSessionQueryPort sessions;
  private final StockSplitPort stockSplitPort;
  private final PriceHistoryCachePort locks;
  private final CurrentAssetPriceResolver livePrices;
  private final FxRateHistoryPort fxRates;
  private final Clock clock;
  private final Duration historyFloorRecheck;
  private final Duration headRetry;

  public DailyPriceHistoryStore(
      DailyPriceBarRepository bars,
      DailyPriceCoverageRepository coverages,
      DailyPriceStoreWriter writer,
      List<DailyCloseProvider> providers,
      TradingSessionQueryPort sessions,
      StockSplitPort stockSplitPort,
      PriceHistoryCachePort locks,
      CurrentAssetPriceResolver livePrices,
      FxRateHistoryPort fxRates,
      Clock clock,
      @Value("${portfolio.price-history.store.history-floor-recheck:P30D}")
          Duration historyFloorRecheck,
      @Value("${portfolio.price-history.store.head-retry:PT6H}") Duration headRetry) {
    this.bars = bars;
    this.coverages = coverages;
    this.writer = writer;
    this.providers = providers;
    this.sessions = sessions;
    this.stockSplitPort = stockSplitPort;
    this.locks = locks;
    this.livePrices = livePrices;
    this.fxRates = fxRates;
    this.clock = clock;
    this.historyFloorRecheck = historyFloorRecheck;
    this.headRetry = headRetry;
  }

  /**
   * La misma serie en dólares, para sumarla con el resto del portafolio (ADR-0034 R6): cada cierre
   * de la BMV se convierte con el FIX de su día (en fin de semana o feriado, el anterior). Un día
   * sin tipo de cambio se omite en lugar de sumarse en pesos.
   */
  public List<PricePoint> seriesInUsd(PriceListing listing, LocalDate from) {
    List<PricePoint> series = series(listing, from);
    if (USD.equalsIgnoreCase(listing.currency()) || series.isEmpty()) {
      return series;
    }
    if (!MXN.equalsIgnoreCase(listing.currency())) {
      return List.of();
    }
    NavigableMap<LocalDate, BigDecimal> fix =
        fxRates.usdMxnRatesBetween(dateOf(series.getFirst()), dateOf(series.getLast()));
    List<PricePoint> converted = new ArrayList<>(series.size());
    for (PricePoint point : series) {
      Map.Entry<LocalDate, BigDecimal> rate = fix.floorEntry(dateOf(point));
      if (rate != null && rate.getValue().signum() > 0) {
        converted.add(
            new PricePoint(
                point.time(),
                point.price().divide(rate.getValue(), PRICE_SCALE, RoundingMode.HALF_UP)));
      }
    }
    if (converted.size() < series.size()) {
      log.warn(
          "{} de {} cierres de {} sin tipo de cambio USD/MXN; se omiten en el total",
          series.size() - converted.size(),
          series.size(),
          listing.symbol());
    }
    return converted;
  }

  /**
   * Cierres desde {@code from} hasta la última sesión terminada, ajustados por splits (D7), más el
   * precio de hoy si la sesión de hoy aún no está guardada (D8). En la moneda del mercado.
   */
  public List<PricePoint> series(PriceListing listing, LocalDate from) {
    Optional<LocalDate> lastSession = sessions.lastCompletedSession(listing.market());
    if (lastSession.isEmpty()) {
      return List.of();
    }
    LocalDate end = lastSession.get();
    if (!from.isAfter(end)) {
      ensureCovered(listing, from, end);
    }
    List<StockSplitData> splits = SplitFactors.splitsOf(stockSplitPort, listing.baseTicker());
    List<PricePoint> series = new ArrayList<>();
    for (DailyPriceBarEntity bar :
        bars.findByMarketAndSymbolAndBarDateBetweenOrderByBarDateAsc(
            listing.market(), listing.symbol(), from, end)) {
      // ADR-0042 D6: DataBursatil manda los festivos de la BMV repitiendo el cierre anterior; esas
      // barras se guardan pero no se sirven. El calendario está en memoria: una búsqueda por barra.
      if (sessions.isClosedDay(listing.market(), bar.getBarDate())) {
        continue;
      }
      BigDecimal factor = SplitFactors.factorFor(splits, startOf(bar.getBarDate()));
      series.add(
          new PricePoint(
              bar.getBarDate().atStartOfDay().toInstant(ZoneOffset.UTC),
              SplitFactors.adjustPrice(bar.getClose(), factor, PRICE_SCALE)));
    }
    todayPoint(listing, end).ifPresent(series::add);
    return series;
  }

  /**
   * D11: cobertura desde {@code from} hasta la última sesión terminada, sin armar la serie ni pedir
   * el precio de hoy. Pasa por el mismo camino que la gráfica (candado, tramos, D6 rev. 3).
   */
  public void prewarm(PriceListing listing, LocalDate from) {
    sessions
        .lastCompletedSession(listing.market())
        .filter(end -> !from.isAfter(end))
        .ifPresent(end -> ensureCovered(listing, from, end));
  }

  // D4: como máximo dos tramos; la cobertura es contigua, así que nunca quedan huecos.
  private void ensureCovered(PriceListing listing, LocalDate from, LocalDate end) {
    Optional<DailyPriceCoverageEntity> coverage =
        coverages.findById(new DailyPriceCoverageId(listing.market(), listing.symbol()));
    List<Segment> missing = new ArrayList<>();
    if (coverage.isEmpty()) {
      missing.add(new Segment(from, end, false, true));
    } else {
      LocalDate coveredFrom = coverage.get().getCoveredFrom();
      LocalDate coveredTo = coverage.get().getCoveredTo();
      if (from.isBefore(coveredFrom) && headDue(coverage.get())) {
        missing.add(new Segment(from, coveredFrom.minusDays(1), true, true));
      }
      if (end.isAfter(coveredTo)) {
        missing.add(new Segment(coveredTo.plusDays(1), end, false, false));
      }
    }
    if (missing.isEmpty()) {
      return;
    }
    String lockKey = "store:" + listing.market();
    // D9: otra petición ya descarga este símbolo; se sirve lo que hay.
    if (!locks.acquireLoadLock(AssetType.STOCK, listing.symbol(), lockKey, LOCK_TTL)) {
      return;
    }
    try {
      for (Segment segment : missing) {
        fetch(listing, segment).ifPresent(fetched -> persist(listing, segment, fetched));
      }
    } finally {
      locks.releaseLoadLock(AssetType.STOCK, listing.symbol(), lockKey);
    }
  }

  /**
   * D6 rev. 3: el tramo anterior a la cobertura que la cadena no alcanzó se vuelve a pedir pasado
   * un plazo. Si un proveedor falló, a las 6 horas; si todos respondieron sin datos tan viejos,
   * cada 30 días, por si un plan o un proveedor nuevo ya llega más atrás.
   */
  private boolean headDue(DailyPriceCoverageEntity coverage) {
    OffsetDateTime checkedAt = coverage.getHeadCheckedAt();
    if (checkedAt == null) {
      return true;
    }
    Duration wait = coverage.getHistoryFloor() != null ? historyFloorRecheck : headRetry;
    return !checkedAt.plus(wait).isAfter(OffsetDateTime.now(clock));
  }

  private void persist(PriceListing listing, Segment segment, Fetched fetched) {
    try {
      writer.save(
          listing,
          fetched.closes(),
          segment.from(),
          segment.to(),
          segment.backward(),
          fetched.head());
    } catch (RuntimeException ex) {
      // Escritura concurrente o falla de la base: la cobertura no cambia y se reintenta después.
      log.warn(
          "No se guardaron cierres de {}/{}: {}",
          listing.market(),
          listing.symbol(),
          ex.getClass().getSimpleName());
    }
  }

  /**
   * Pide el tramo a la cadena. En la cola (D13) basta la primera respuesta. En el inicio de un
   * tramo (D6 rev. 3) un proveedor con menos historia, o sin el símbolo, no lo cierra: lo que le
   * faltó se pide al siguiente, y el resultado dice si alguno llegó al inicio pedido.
   */
  private Optional<Fetched> fetch(PriceListing listing, Segment segment) {
    List<SourcedClose> merged = new ArrayList<>();
    LocalDate pendingTo = segment.to();
    boolean answered = false;
    boolean failed = false;
    boolean reached = false;
    for (DailyCloseProvider provider : providers) {
      if (!provider.supports(listing.market())) {
        continue;
      }
      Segment ask = new Segment(segment.from(), pendingTo, segment.backward(), segment.head());
      try {
        List<DailyClose> closes =
            toRaw(
                listing,
                provider,
                provider.fetchDailyCloses(listing.market(), listing.symbol(), ask.from(), ask.to()),
                ask);
        log.info(
            "Cierres de {}/{} {}..{} servidos por {} ({} sesiones)",
            listing.market(),
            listing.symbol(),
            ask.from(),
            ask.to(),
            provider.name(),
            closes.size());
        answered = true;
        closes.forEach(c -> merged.add(new SourcedClose(c.date(), c.close(), provider.name())));
        Optional<LocalDate> first =
            closes.stream().map(DailyClose::date).min(Comparator.naturalOrder());
        if (first.isPresent()
            && !first.get().isAfter(segment.from().plusDays(HEAD_TOLERANCE_DAYS))) {
          reached = true;
          break;
        }
        if (!segment.head()) {
          break;
        }
        if (first.isPresent()) {
          pendingTo = first.get().minusDays(1);
        }
      } catch (RuntimeException ex) {
        failed = true;
        log.info(
            "{} no dio cierres de {}/{}: {}",
            provider.name(),
            listing.market(),
            listing.symbol(),
            ex.getClass().getSimpleName());
      }
    }
    if (!answered) {
      // Todos fallaron: la cobertura no cambia (D5) y se sirve lo guardado.
      return Optional.empty();
    }
    HeadOutcome head =
        reached ? HeadOutcome.REACHED : failed ? HeadOutcome.INCOMPLETE : HeadOutcome.EXHAUSTED;
    if (segment.head() && head != HeadOutcome.REACHED) {
      log.info(
          "Ningun proveedor tiene cierres de {}/{} desde {} ({})",
          listing.market(),
          listing.symbol(),
          segment.from(),
          head);
    }
    return Optional.of(new Fetched(merged, head));
  }

  // D2/R3: se guarda siempre el cierre crudo; un precio ajustado por splits se des-ajusta.
  private List<DailyClose> toRaw(
      PriceListing listing, DailyCloseProvider provider, List<DailyClose> closes, Segment segment) {
    List<StockSplitData> splits =
        provider.splitAdjusted(listing.market())
            ? SplitFactors.splitsOf(stockSplitPort, listing.baseTicker())
            : List.of();
    // Se guarda todo lo que mandó el proveedor, incluso en días que hoy figuran como festivos
    // (ADR-0042 D6): si el calendario se corrige, la barra real ya está y vuelve a mostrarse.
    return closes.stream()
        .filter(c -> c.date() != null && c.close() != null && c.close().signum() > 0)
        .filter(c -> !c.date().isBefore(segment.from()) && !c.date().isAfter(segment.to()))
        .map(
            c ->
                new DailyClose(
                    c.date(),
                    c.close().multiply(SplitFactors.factorFor(splits, startOf(c.date())))))
        .toList();
  }

  private Optional<PricePoint> todayPoint(PriceListing listing, LocalDate lastSession) {
    Optional<LocalDate> today = sessions.tradingToday(listing.market());
    if (today.isEmpty() || !today.get().isAfter(lastSession)) {
      return Optional.empty();
    }
    return livePrices
        .currentQuote(listing.symbol(), AssetType.STOCK.name(), listing.mic(), List::of)
        .filter(quote -> listing.currency().equalsIgnoreCase(quote.currency()))
        .map(
            quote ->
                new PricePoint(
                    today.get().atStartOfDay().toInstant(ZoneOffset.UTC), quote.amount()));
  }

  private static LocalDate dateOf(PricePoint point) {
    return point.time().atZone(ZoneOffset.UTC).toLocalDate();
  }

  private static OffsetDateTime startOf(LocalDate date) {
    return date.atStartOfDay().atOffset(ZoneOffset.UTC);
  }

  /**
   * @param head es el inicio de lo que se sabe del símbolo (primera descarga o tramo hacia atrás):
   *     ahí se recorre la cadena completa (D6 rev. 3)
   */
  private record Segment(LocalDate from, LocalDate to, boolean backward, boolean head) {}

  private record Fetched(List<SourcedClose> closes, HeadOutcome head) {}
}
