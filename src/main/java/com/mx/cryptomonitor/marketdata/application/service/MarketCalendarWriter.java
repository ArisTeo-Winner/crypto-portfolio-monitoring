package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarChangedEvent;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayResolution;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarReconciler;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayObservationEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Escritura del calendario en una sola transacción (ADR-0042 D4): reemplaza lo que cada fuente dijo
 * en el rango que de verdad revisó, concilia cada día hábil del rango y aplica la diferencia a
 * {@code market_holiday}. Separado de la ingesta para que las llamadas a proveedores no ocurran
 * dentro de la transacción.
 */
@Service
@Slf4j
public class MarketCalendarWriter {

  private static final int NAME_MAX = 80;

  private final MarketHolidayObservationRepository observations;
  private final MarketHolidayRepository holidays;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public MarketCalendarWriter(
      MarketHolidayObservationRepository observations,
      MarketHolidayRepository holidays,
      ApplicationEventPublisher events,
      Clock clock) {
    this.observations = observations;
    this.holidays = holidays;
    this.events = events;
    this.clock = clock;
  }

  /** Observaciones de una fuente para el tramo que revisó. */
  public record SourceReport(
      HolidaySource source,
      LocalDate coveredFrom,
      LocalDate coveredTo,
      List<HolidayObservation> observations) {}

  /** Cambios aplicados a {@code market_holiday} y días con desacuerdo entre fuentes. */
  public record CalendarChange(
      int added, int updated, int removed, Map<LocalDate, HolidayResolution> dissent) {

    public boolean isEmpty() {
      return added == 0 && updated == 0 && removed == 0;
    }
  }

  @Transactional
  public CalendarChange apply(
      Market market, LocalDate from, LocalDate to, List<SourceReport> reports) {
    Instant now = clock.instant();
    for (SourceReport report : reports) {
      replaceEvidence(market, report, now);
    }
    return reconcile(market, from, to, now);
  }

  private void replaceEvidence(Market market, SourceReport report, Instant now) {
    observations.deleteCovered(
        market.name(), report.source(), report.coveredFrom(), report.coveredTo());
    Map<LocalDate, HolidayObservation> byDate = new HashMap<>();
    for (HolidayObservation observation : report.observations()) {
      LocalDate date = observation.date();
      if (observation.source() == report.source()
          && !date.isBefore(report.coveredFrom())
          && !date.isAfter(report.coveredTo())) {
        byDate.put(date, observation);
      }
    }
    observations.saveAll(
        byDate.values().stream()
            .map(
                o ->
                    MarketHolidayObservationEntity.builder()
                        .market(market.name())
                        .holidayDate(o.date())
                        .source(o.source())
                        .verdict(o.verdict())
                        .earlyClose(o.earlyClose())
                        .name(truncate(o.name()))
                        .observedAt(now)
                        .build())
            .toList());
  }

  private CalendarChange reconcile(Market market, LocalDate from, LocalDate to, Instant now) {
    LocalDate today = LocalDate.now(clock.withZone(market.zone()));
    Map<LocalDate, List<HolidayObservation>> evidence =
        observations.findByMarketAndHolidayDateBetween(market.name(), from, to).stream()
            .map(MarketHolidayObservationEntity::toObservation)
            .collect(Collectors.groupingBy(HolidayObservation::date));
    Map<LocalDate, MarketHolidayEntity> current =
        holidays.findByMarketAndHolidayDateBetween(market.name(), from, to).stream()
            .collect(Collectors.toMap(MarketHolidayEntity::getHolidayDate, Function.identity()));

    List<MarketHolidayEntity> toSave = new ArrayList<>();
    List<MarketHolidayEntity> toDelete = new ArrayList<>();
    Map<LocalDate, HolidayResolution> dissent = new HashMap<>();
    int added = 0;
    int updated = 0;
    for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
      if (isWeekend(day)) {
        continue;
      }
      HolidayResolution resolution =
          MarketCalendarReconciler.resolve(
              evidence.getOrDefault(day, List.of()), day.isBefore(today));
      if (resolution.hasDissent()) {
        dissent.put(day, resolution);
      }
      MarketHolidayEntity existing = current.get(day);
      if (!resolution.applies()) {
        if (existing != null) {
          toDelete.add(existing);
        }
        continue;
      }
      if (existing == null) {
        toSave.add(newRow(market, day, resolution, now));
        added++;
      } else if (differs(existing, resolution)) {
        copy(resolution, existing, now);
        toSave.add(existing);
        updated++;
      }
    }
    holidays.deleteAll(toDelete);
    holidays.saveAll(toSave);
    if (!toSave.isEmpty() || !toDelete.isEmpty()) {
      Set<LocalDate> changed = new TreeSet<>();
      toSave.forEach(h -> changed.add(h.getHolidayDate()));
      toDelete.forEach(h -> changed.add(h.getHolidayDate()));
      events.publishEvent(new MarketCalendarChangedEvent(market, changed));
    }
    return new CalendarChange(added, updated, toDelete.size(), dissent);
  }

  private static MarketHolidayEntity newRow(
      Market market, LocalDate day, HolidayResolution resolution, Instant now) {
    MarketHolidayEntity row =
        MarketHolidayEntity.builder().market(market.name()).holidayDate(day).build();
    copy(resolution, row, now);
    return row;
  }

  private static void copy(HolidayResolution resolution, MarketHolidayEntity row, Instant now) {
    row.setName(nameOf(resolution));
    row.setEarlyClose(resolution.earlyClose());
    row.setStatus(resolution.status().name());
    row.setSources(sourcesOf(resolution));
    row.setResolvedAt(now);
  }

  private static boolean differs(MarketHolidayEntity row, HolidayResolution resolution) {
    return !Objects.equals(row.getName(), nameOf(resolution))
        || !Objects.equals(row.getEarlyClose(), resolution.earlyClose())
        || !Objects.equals(row.getStatus(), resolution.status().name())
        || !Objects.equals(row.getSources(), sourcesOf(resolution));
  }

  private static String nameOf(HolidayResolution resolution) {
    String name = resolution.name() == null ? "Cierre" : resolution.name();
    return truncate(name);
  }

  private static String sourcesOf(HolidayResolution resolution) {
    return resolution.sources().stream().sorted().map(Enum::name).collect(Collectors.joining(","));
  }

  private static boolean isWeekend(LocalDate date) {
    return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
  }

  private static String truncate(String value) {
    if (value == null) {
      return null;
    }
    return value.length() > NAME_MAX ? value.substring(0, NAME_MAX) : value;
  }
}
