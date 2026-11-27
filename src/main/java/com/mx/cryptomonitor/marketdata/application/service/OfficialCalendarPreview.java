package com.mx.cryptomonitor.marketdata.application.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarPreviewResponse;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarPublicationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayObservationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.PublicationDay;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

/**
 * Vista previa de una publicación (ADR-0043 D3): la compara con el calendario vigente y con lo que
 * dijo cada fuente automática del mismo año, para que quien la publica vea el impacto antes.
 */
@Component
public class OfficialCalendarPreview {

  private static final Set<HolidaySource> NOT_WITNESSES =
      Set.of(HolidaySource.BMV_OFFICIAL, HolidaySource.MANUAL);

  private final MarketHolidayRepository holidays;
  private final MarketHolidayObservationRepository observations;

  public OfficialCalendarPreview(
      MarketHolidayRepository holidays, MarketHolidayObservationRepository observations) {
    this.holidays = holidays;
    this.observations = observations;
  }

  public CalendarPreviewResponse of(MarketCalendarPublicationEntity publication) {
    LocalDate from = LocalDate.of(publication.year(), 1, 1);
    LocalDate to = LocalDate.of(publication.year(), 12, 31);
    String market = publication.getMarket();

    Map<LocalDate, PublicationDay> listed =
        publication.getDays().stream()
            .filter(d -> !isWeekend(d.getHolidayDate()))
            .collect(Collectors.toMap(PublicationDay::getHolidayDate, Function.identity()));
    List<LocalDate> weekend =
        publication.getDays().stream()
            .map(PublicationDay::getHolidayDate)
            .filter(OfficialCalendarPreview::isWeekend)
            .sorted()
            .toList();

    Map<LocalDate, MarketHolidayEntity> current =
        holidays.findByMarketAndHolidayDateBetween(market, from, to).stream()
            .filter(h -> !isWeekend(h.getHolidayDate()))
            .collect(Collectors.toMap(MarketHolidayEntity::getHolidayDate, Function.identity()));
    List<LocalDate> added = sortedMinus(listed.keySet(), current.keySet());
    List<LocalDate> removed = sortedMinus(current.keySet(), listed.keySet());
    List<LocalDate> changed =
        listed.keySet().stream()
            .filter(current::containsKey)
            .filter(
                d -> !Objects.equals(current.get(d).getEarlyClose(), listed.get(d).getEarlyClose()))
            .sorted()
            .toList();

    Map<HolidaySource, Set<LocalDate>> closedBySource = new EnumMap<>(HolidaySource.class);
    for (MarketHolidayObservationEntity o :
        observations.findByMarketAndHolidayDateBetween(market, from, to)) {
      if (!NOT_WITNESSES.contains(o.getSource())) {
        Set<LocalDate> dates = closedBySource.computeIfAbsent(o.getSource(), s -> new TreeSet<>());
        if (o.getVerdict().closes()) {
          dates.add(o.getHolidayDate());
        }
      }
    }
    List<CalendarPreviewResponse.Witness> witnesses = new ArrayList<>();
    List<String> warnings = new ArrayList<>();
    closedBySource.forEach(
        (source, closed) ->
            witnesses.add(
                new CalendarPreviewResponse.Witness(
                    source,
                    (int) listed.keySet().stream().filter(closed::contains).count(),
                    sortedMinus(listed.keySet(), closed),
                    sortedMinus(closed, listed.keySet()))));
    if (!closedBySource.containsKey(HolidaySource.FMP)) {
      warnings.add("FMP aún no tiene datos de " + publication.year());
    }
    if (witnesses.stream().allMatch(w -> w.onlyInPublication().size() == listed.size())) {
      warnings.add("Ninguna fuente automática confirma estos días: revisa la captura");
    }
    if (!removed.isEmpty()) {
      warnings.add("Se quitarán " + removed.size() + " días que hoy se tratan como cerrados");
    }

    return new CalendarPreviewResponse(
        new CalendarPreviewResponse.Summary(publication.getDays().size(), listed.size(), weekend),
        new CalendarPreviewResponse.Diff(added, removed, changed),
        witnesses,
        warnings);
  }

  private static List<LocalDate> sortedMinus(Set<LocalDate> a, Set<LocalDate> b) {
    return a.stream().filter(d -> !b.contains(d)).sorted().toList();
  }

  private static boolean isWeekend(LocalDate date) {
    return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
  }
}
