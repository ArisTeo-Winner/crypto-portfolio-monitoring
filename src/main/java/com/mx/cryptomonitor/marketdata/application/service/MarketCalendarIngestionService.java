package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.CalendarChange;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.SourceReport;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.ResolutionStatus;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Ingesta del calendario multi-fuente (ADR-0042 D4). Pregunta a cada fuente por separado, sin
 * transacción abierta, y entrega lo observado a {@link MarketCalendarWriter}, que concilia y aplica
 * la diferencia a {@code market_holiday}.
 *
 * <ul>
 *   <li>Al arrancar: si el mercado nunca se cargó, carga todo el histórico (la BMV desde 2006); si
 *       ya se cargó, refresca la ventana mensual.
 *   <li>Cada mes: hoy − 1 año hasta el 31 de diciembre de dentro de dos años.
 * </ul>
 *
 * <p>Una fuente que falla no detiene a las demás y conserva lo que había dicho antes. Los mercados
 * gestionados salen de {@code marketdata.calendar.ingestion.markets}: desde F4, la BMV y EUA.
 */
@Service
@Slf4j
public class MarketCalendarIngestionService {

  static final LocalDate HISTORY_START = LocalDate.of(2006, 1, 1);

  private static final int VERIFICATION_LOOKBACK_DAYS = 10;

  private final List<HolidayCalendarSource> sources;
  private final MarketCalendarWriter writer;
  private final MarketHolidayObservationRepository observations;
  private final MarketHolidayRepository holidays;
  private final MarketCalendarMetrics metrics;
  private final Clock clock;
  private final boolean enabled;
  private final Set<Market> markets;

  public MarketCalendarIngestionService(
      List<HolidayCalendarSource> sources,
      MarketCalendarWriter writer,
      MarketHolidayObservationRepository observations,
      MarketHolidayRepository holidays,
      MarketCalendarMetrics metrics,
      Clock clock,
      @Value("${marketdata.calendar.ingestion.enabled:true}") boolean enabled,
      @Value("${marketdata.calendar.ingestion.markets:MX_BMV,US_EQUITY}") Set<Market> markets) {
    this.sources = sources;
    this.writer = writer;
    this.observations = observations;
    this.holidays = holidays;
    this.metrics = metrics;
    this.clock = clock;
    this.enabled = enabled;
    this.markets = markets;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void onStartup() {
    if (!enabled) {
      return;
    }
    for (Market market : markets) {
      run(market, needsBackfill(market) ? backfillRange(market) : refreshRange(market));
    }
  }

  @Scheduled(cron = "${marketdata.calendar.ingestion.cron:0 0 3 1 * *}")
  public void scheduledRefresh() {
    if (!enabled) {
      return;
    }
    for (Market market : markets) {
      run(market, refreshRange(market));
    }
  }

  /**
   * Verificación diaria (ADR-0042 F2, R2): Banxico publica el FIX hacia mediodía, así que por la
   * tarde ya se sabe si los últimos días hábiles tuvieron sesión. Confirma o veta los festivos
   * provisionales sin esperar al refresco mensual.
   */
  @Scheduled(
      cron = "${marketdata.calendar.verification.cron:0 30 13 * * MON-FRI}",
      zone = "America/Mexico_City")
  public void dailyVerification() {
    if (!enabled) {
      return;
    }
    for (Market market : markets) {
      LocalDate today = LocalDate.now(clock.withZone(market.zone()));
      try {
        ingest(
            market,
            today.minusDays(VERIFICATION_LOOKBACK_DAYS),
            today.minusDays(1),
            source -> source.kind() == HolidayCalendarSource.SourceKind.EVIDENCE);
      } catch (RuntimeException ex) {
        log.warn("Calendario {}: la verificación diaria falló", market, ex);
      }
    }
  }

  /** Ingesta un rango; devuelve los cambios aplicados a {@code market_holiday}. */
  public CalendarChange ingest(Market market, LocalDate from, LocalDate to) {
    return ingest(market, from, to, source -> true);
  }

  private CalendarChange ingest(
      Market market, LocalDate from, LocalDate to, Predicate<HolidayCalendarSource> which) {
    List<SourceReport> reports = new ArrayList<>();
    for (HolidayCalendarSource source : sources) {
      if (!source.supports(market) || !which.test(source)) {
        continue;
      }
      try {
        HolidaySnapshot snapshot = source.observe(market, from, to);
        metrics.sourceFetched(
            market,
            source.source(),
            snapshot.coversAnything()
                ? MarketCalendarMetrics.FetchOutcome.OK
                : MarketCalendarMetrics.FetchOutcome.EMPTY);
        if (snapshot.coversAnything()) {
          reports.add(
              new SourceReport(
                  source.source(),
                  snapshot.coveredFrom(),
                  snapshot.coveredTo(),
                  snapshot.observations()));
          log.info(
              "Calendario {}: {} revisó {}..{} ({} observaciones)",
              market,
              source.source(),
              snapshot.coveredFrom(),
              snapshot.coveredTo(),
              snapshot.observations().size());
        }
      } catch (RuntimeException ex) {
        metrics.sourceFetched(market, source.source(), outcomeOf(ex));
        log.warn(
            "Calendario {}: {} no respondió ({}); se conserva lo que había dicho",
            market,
            source.source(),
            ex.getClass().getSimpleName());
      }
    }
    CalendarChange change = writer.apply(market, from, to, reports);
    logOutcome(market, from, to, change);
    metrics.disputes(market, change.dissent().size());
    refreshGauges(market);
    return change;
  }

  private void refreshGauges(Market market) {
    metrics.provisional(
        market,
        holidays.countByMarketAndStatus(market.name(), ResolutionStatus.PROVISIONAL.name()));
    holidays
        .findTopByMarketOrderByHolidayDateDesc(market.name())
        .ifPresent(last -> metrics.coverageUntil(market, last.getHolidayDate().getYear()));
  }

  // Sin depender del cliente HTTP: WebClient nombra así sus excepciones de 401 y 403.
  private static MarketCalendarMetrics.FetchOutcome outcomeOf(RuntimeException ex) {
    String name = ex.getClass().getSimpleName();
    return name.equals("Unauthorized") || name.equals("Forbidden")
        ? MarketCalendarMetrics.FetchOutcome.UNAUTHORIZED
        : MarketCalendarMetrics.FetchOutcome.ERROR;
  }

  private void run(Market market, Range range) {
    try {
      ingest(market, range.from(), range.to());
    } catch (DataIntegrityViolationException ex) {
      // Otra instancia aplicó el mismo calendario al mismo tiempo; la siguiente corrida converge.
      log.info(
          "Calendario {}: escritura concurrente, se reintenta en la siguiente corrida", market);
    } catch (RuntimeException ex) {
      log.warn("Calendario {}: la ingesta falló; se conserva el calendario actual", market, ex);
    }
  }

  // El histórico ya se cargó si la fuente que más atrás llega tiene evidencia vieja: las reglas de
  // la BMV cubren 2006; para EUA, FMP basta con que tenga más de dos años (su inicio no es fijo).
  private boolean needsBackfill(Market market) {
    boolean bmv = market == Market.MX_BMV;
    HolidaySource historian = bmv ? HolidaySource.BMV_RULES : HolidaySource.FMP;
    LocalDate oldEnough =
        bmv
            ? HISTORY_START.plusYears(1)
            : LocalDate.now(clock.withZone(market.zone())).minusYears(2);
    return !observations.existsByMarketAndSourceAndHolidayDateLessThanEqual(
        market.name(), historian, oldEnough);
  }

  private Range backfillRange(Market market) {
    LocalDate today = LocalDate.now(clock.withZone(market.zone()));
    return new Range(HISTORY_START, LocalDate.of(today.getYear() + 1, 12, 31));
  }

  private Range refreshRange(Market market) {
    LocalDate today = LocalDate.now(clock.withZone(market.zone()));
    return new Range(today.minusYears(1), LocalDate.of(today.getYear() + 2, 12, 31));
  }

  private record Range(LocalDate from, LocalDate to) {}

  private static void logOutcome(Market market, LocalDate from, LocalDate to, CalendarChange c) {
    if (!c.isEmpty()) {
      log.info(
          "Calendario {} {}..{}: {} días nuevos, {} actualizados, {} retirados",
          market,
          from,
          to,
          c.added(),
          c.updated(),
          c.removed());
    }
    c.dissent()
        .forEach(
            (date, resolution) ->
                log.warn(
                    "Calendario {}: desacuerdo el {} — se decidió {} ({}) con {}; en contra: {}",
                    market,
                    date,
                    resolution.verdict(),
                    resolution.status(),
                    join(resolution.sources()),
                    join(resolution.dissenters())));
  }

  private static String join(Set<HolidaySource> sources) {
    return sources.isEmpty()
        ? "-"
        : sources.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
  }
}
