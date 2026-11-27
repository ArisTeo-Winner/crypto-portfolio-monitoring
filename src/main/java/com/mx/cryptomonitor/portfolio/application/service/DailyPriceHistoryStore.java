package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitData;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider;
import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider.DailyClose;
import com.mx.cryptomonitor.portfolio.application.port.out.PriceHistoryCachePort;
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

  private final DailyPriceBarRepository bars;
  private final DailyPriceCoverageRepository coverages;
  private final DailyPriceStoreWriter writer;
  private final List<DailyCloseProvider> providers;
  private final TradingSessionQueryPort sessions;
  private final StockSplitPort stockSplitPort;
  private final PriceHistoryCachePort locks;
  private final CurrentAssetPriceResolver livePrices;
  private final FxRateHistoryPort fxRates;

  public DailyPriceHistoryStore(
      DailyPriceBarRepository bars,
      DailyPriceCoverageRepository coverages,
      DailyPriceStoreWriter writer,
      List<DailyCloseProvider> providers,
      TradingSessionQueryPort sessions,
      StockSplitPort stockSplitPort,
      PriceHistoryCachePort locks,
      CurrentAssetPriceResolver livePrices,
      FxRateHistoryPort fxRates) {
    this.bars = bars;
    this.coverages = coverages;
    this.writer = writer;
    this.providers = providers;
    this.sessions = sessions;
    this.stockSplitPort = stockSplitPort;
    this.locks = locks;
    this.livePrices = livePrices;
    this.fxRates = fxRates;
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

  // D4: como máximo dos tramos; la cobertura es contigua, así que nunca quedan huecos.
  private void ensureCovered(PriceListing listing, LocalDate from, LocalDate end) {
    Optional<DailyPriceCoverageEntity> coverage =
        coverages.findById(new DailyPriceCoverageId(listing.market(), listing.symbol()));
    List<Segment> missing = new ArrayList<>();
    if (coverage.isEmpty()) {
      missing.add(new Segment(from, end, false));
    } else {
      LocalDate coveredFrom = coverage.get().getCoveredFrom();
      LocalDate coveredTo = coverage.get().getCoveredTo();
      if (from.isBefore(coveredFrom)) {
        missing.add(new Segment(from, coveredFrom.minusDays(1), true));
      }
      if (end.isAfter(coveredTo)) {
        missing.add(new Segment(coveredTo.plusDays(1), end, false));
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

  private void persist(PriceListing listing, Segment segment, Fetched fetched) {
    try {
      writer.save(
          listing,
          fetched.provider(),
          fetched.closes(),
          segment.from(),
          segment.to(),
          segment.backward());
    } catch (RuntimeException ex) {
      // Escritura concurrente o falla de la base: la cobertura no cambia y se reintenta después.
      log.warn(
          "No se guardaron cierres de {}/{}: {}",
          listing.market(),
          listing.symbol(),
          ex.getClass().getSimpleName());
    }
  }

  private Optional<Fetched> fetch(PriceListing listing, Segment segment) {
    for (DailyCloseProvider provider : providers) {
      if (!provider.supports(listing.market())) {
        continue;
      }
      try {
        List<DailyClose> closes =
            provider.fetchDailyCloses(
                listing.market(), listing.symbol(), segment.from(), segment.to());
        log.info(
            "Cierres de {}/{} {}..{} servidos por {} ({} sesiones)",
            listing.market(),
            listing.symbol(),
            segment.from(),
            segment.to(),
            provider.name(),
            closes.size());
        return Optional.of(new Fetched(provider.name(), toRaw(listing, provider, closes, segment)));
      } catch (RuntimeException ex) {
        log.info(
            "{} no dio cierres de {}/{}: {}",
            provider.name(),
            listing.market(),
            listing.symbol(),
            ex.getClass().getSimpleName());
      }
    }
    // Todos fallaron: la cobertura no cambia (D5) y se sirve lo guardado.
    return Optional.empty();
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

  private record Segment(LocalDate from, LocalDate to, boolean backward) {}

  private record Fetched(String provider, List<DailyClose> closes) {}
}
