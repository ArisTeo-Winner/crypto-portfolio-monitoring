package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarCommandResult;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarYearStatusResponse;
import com.mx.cryptomonitor.marketdata.application.dto.response.OfficialCalendarPublicationResponse;
import com.mx.cryptomonitor.marketdata.application.mapper.CalendarAdminMapper;
import com.mx.cryptomonitor.marketdata.application.port.in.OfficialCalendarUseCase;
import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort;
import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort.Action;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.CalendarChange;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.SourceReport;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarApprovalRequiredException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationNotFoundException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarVersionMismatchException;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayResolution;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarOverrideEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarPublicationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarReconciler;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayObservationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarDraft;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarRules;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarStatus;
import com.mx.cryptomonitor.marketdata.domain.model.PublicationDay;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarOverrideRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarPublicationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Publicación administrada del calendario oficial (ADR-0043). Publicar convierte la lista completa
 * del año en observaciones {@code BMV_OFFICIAL} (cierre para los días listados, sesión para el
 * resto de los días hábiles) y concilia ese año en la misma transacción, junto con la auditoría.
 */
@Service
@Slf4j
public class OfficialCalendarPublicationService implements OfficialCalendarUseCase {

  private final MarketCalendarPublicationRepository publications;
  private final MarketCalendarOverrideRepository overrides;
  private final MarketHolidayRepository holidays;
  private final MarketHolidayObservationRepository observations;
  private final MarketCalendarWriter writer;
  private final OfficialCalendarPreview preview;
  private final CalendarAuditPort audit;
  private final MarketCalendarMetrics metrics;
  private final Clock clock;
  private final boolean requireSecondApprover;

  public OfficialCalendarPublicationService(
      MarketCalendarPublicationRepository publications,
      MarketCalendarOverrideRepository overrides,
      MarketHolidayRepository holidays,
      MarketHolidayObservationRepository observations,
      MarketCalendarWriter writer,
      OfficialCalendarPreview preview,
      CalendarAuditPort audit,
      MarketCalendarMetrics metrics,
      Clock clock,
      @Value("${market-calendar.publication.require-second-approver:false}")
          boolean requireSecondApprover) {
    this.publications = publications;
    this.overrides = overrides;
    this.holidays = holidays;
    this.observations = observations;
    this.writer = writer;
    this.preview = preview;
    this.audit = audit;
    this.metrics = metrics;
    this.clock = clock;
    this.requireSecondApprover = requireSecondApprover;
  }

  @Override
  @Transactional(readOnly = true)
  public CalendarYearStatusResponse yearStatus(Market market, int year) {
    LocalDate from = LocalDate.of(year, 1, 1);
    LocalDate to = LocalDate.of(year, 12, 31);
    LocalDate today = today(market);

    CalendarYearStatusResponse.Official official =
        publications
            .findByMarketAndCalendarYearAndStatus(
                market.name(), (short) year, OfficialCalendarStatus.PUBLISHED)
            .map(
                p ->
                    new CalendarYearStatusResponse.Official(
                        p.getId(), p.getVersion(), p.getPublishedAt(), p.getSourceUrl()))
            .orElse(null);

    List<CalendarYearStatusResponse.AppliedDay> applied =
        holidays.findByMarketAndHolidayDateBetween(market.name(), from, to).stream()
            .sorted(Comparator.comparing(MarketHolidayEntity::getHolidayDate))
            .map(
                h ->
                    new CalendarYearStatusResponse.AppliedDay(
                        h.getHolidayDate(),
                        h.getName(),
                        h.getEarlyClose(),
                        h.getStatus(),
                        Arrays.stream(h.getSources().split(","))
                            .filter(s -> !s.isBlank())
                            .toList()))
            .toList();

    List<MarketHolidayObservationEntity> evidence =
        observations.findByMarketAndHolidayDateBetween(market.name(), from, to);
    Map<LocalDate, List<HolidayObservation>> byDate =
        evidence.stream()
            .map(MarketHolidayObservationEntity::toObservation)
            .collect(Collectors.groupingBy(HolidayObservation::date));
    List<CalendarYearStatusResponse.Disagreement> disagreements = new ArrayList<>();
    byDate.keySet().stream()
        .sorted()
        .filter(d -> d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY)
        .forEach(
            date -> {
              HolidayResolution r =
                  MarketCalendarReconciler.resolve(byDate.get(date), date.isBefore(today));
              if (r.hasDissent()) {
                disagreements.add(
                    new CalendarYearStatusResponse.Disagreement(
                        date,
                        r.verdict(),
                        r.status(),
                        r.sources().stream().sorted().toList(),
                        r.dissenters().stream().sorted().toList()));
              }
            });

    List<CalendarYearStatusResponse.Coverage> coverage =
        evidence.stream()
            .collect(Collectors.groupingBy(MarketHolidayObservationEntity::getSource))
            .entrySet()
            .stream()
            .sorted(Map.Entry.comparingByKey())
            .map(
                e ->
                    new CalendarYearStatusResponse.Coverage(
                        e.getKey(),
                        e.getValue().stream()
                            .map(MarketHolidayObservationEntity::getHolidayDate)
                            .min(Comparator.naturalOrder())
                            .orElse(null),
                        e.getValue().stream()
                            .map(MarketHolidayObservationEntity::getHolidayDate)
                            .max(Comparator.naturalOrder())
                            .orElse(null)))
            .toList();

    return new CalendarYearStatusResponse(
        market,
        year,
        official,
        applied,
        disagreements,
        coverage,
        overrides
            .findByMarketAndStatusAndOverrideDateBetween(
                market.name(), MarketCalendarOverrideEntity.ACTIVE, from, to)
            .stream()
            .map(CalendarAdminMapper::toResponse)
            .toList());
  }

  @Override
  @Transactional
  public CalendarCommandResult<OfficialCalendarPublicationResponse> createDraft(
      Market market, int year, OfficialCalendarDraft draft, UUID actor, String idempotencyKey) {
    Optional<MarketCalendarPublicationEntity> replay =
        publications.findByCreatedByAndIdempotencyKey(actor, idempotencyKey);
    if (replay.isPresent()) {
      return new CalendarCommandResult<>(view(replay.get()), true);
    }
    OfficialCalendarRules.validateDraft(market, year, draft, today(market));
    int version =
        publications
            .findTopByMarketAndCalendarYearOrderByVersionDesc(market.name(), (short) year)
            .map(p -> p.getVersion() + 1)
            .orElse(1);
    MarketCalendarPublicationEntity publication =
        publications.saveAndFlush(
            MarketCalendarPublicationEntity.draft(
                market, year, version, draft, actor, clock.instant(), idempotencyKey));
    audit.record(
        Action.DRAFT_CREATED,
        actor,
        describe(publication) + " creada con " + publication.getDays().size() + " días");
    return new CalendarCommandResult<>(view(publication), false);
  }

  @Override
  @Transactional(readOnly = true)
  public OfficialCalendarPublicationResponse get(Market market, UUID publicationId) {
    return view(load(market, publicationId));
  }

  @Override
  @Transactional
  public OfficialCalendarPublicationResponse reviseDraft(
      Market market,
      UUID publicationId,
      long expectedVersion,
      OfficialCalendarDraft draft,
      UUID actor) {
    MarketCalendarPublicationEntity publication =
        loadForChange(market, publicationId, expectedVersion);
    OfficialCalendarRules.validateDraft(market, publication.year(), draft, today(market));
    publication.reviseDraft(draft);
    publications.saveAndFlush(publication);
    audit.record(
        Action.DRAFT_UPDATED,
        actor,
        describe(publication) + " editada; ahora con " + publication.getDays().size() + " días");
    return view(publication);
  }

  @Override
  @Transactional
  public OfficialCalendarPublicationResponse publish(
      Market market, UUID publicationId, long expectedVersion, UUID actor) {
    MarketCalendarPublicationEntity publication =
        loadForChange(market, publicationId, expectedVersion);
    if (requireSecondApprover && publication.getCreatedBy().equals(actor)) {
      throw new CalendarApprovalRequiredException();
    }
    // La vigente se cierra y se escribe primero: el índice único admite una sola publicada por año.
    Optional<MarketCalendarPublicationEntity> current =
        publications.findByMarketAndCalendarYearAndStatus(
            market.name(), (short) publication.year(), OfficialCalendarStatus.PUBLISHED);
    current.ifPresent(
        c -> {
          c.supersede(actor, clock.instant());
          publications.saveAndFlush(c);
        });
    publication.publish(
        actor, clock.instant(), current.map(MarketCalendarPublicationEntity::getId).orElse(null));
    publications.saveAndFlush(publication);

    LocalDate from = LocalDate.of(publication.year(), 1, 1);
    LocalDate to = LocalDate.of(publication.year(), 12, 31);
    CalendarChange change =
        writer.apply(
            market,
            from,
            to,
            List.of(
                new SourceReport(
                    HolidaySource.BMV_OFFICIAL, from, to, officialObservations(publication))));
    metrics.publicationPublished(market);
    audit.record(
        Action.PUBLISHED,
        actor,
        describe(publication)
            + " publicada"
            + current.map(c -> " (reemplaza v" + c.getVersion() + ")").orElse("")
            + "; market_holiday: +"
            + change.added()
            + " ~"
            + change.updated()
            + " -"
            + change.removed());
    log.info("Calendario oficial {} publicado por {}", describe(publication), actor);
    return view(publication);
  }

  @Override
  @Transactional
  public OfficialCalendarPublicationResponse withdraw(
      Market market, UUID publicationId, long expectedVersion, String reason, UUID actor) {
    OfficialCalendarRules.validateReason(reason);
    MarketCalendarPublicationEntity publication =
        loadForChange(market, publicationId, expectedVersion);
    publication.withdraw(actor, clock.instant(), reason);
    publications.saveAndFlush(publication);
    LocalDate from = LocalDate.of(publication.year(), 1, 1);
    LocalDate to = LocalDate.of(publication.year(), 12, 31);
    // Sin calendario oficial, el año vuelve a decidirse por las fuentes automáticas.
    CalendarChange change =
        writer.apply(
            market,
            from,
            to,
            List.of(new SourceReport(HolidaySource.BMV_OFFICIAL, from, to, List.of())));
    audit.record(
        Action.WITHDRAWN,
        actor,
        describe(publication)
            + " retirada: "
            + reason.trim()
            + "; market_holiday: +"
            + change.added()
            + " ~"
            + change.updated()
            + " -"
            + change.removed());
    return view(publication);
  }

  @Override
  @Transactional
  public void discardDraft(Market market, UUID publicationId, long expectedVersion, UUID actor) {
    MarketCalendarPublicationEntity publication =
        loadForChange(market, publicationId, expectedVersion);
    publication.discard(actor, clock.instant());
    publications.saveAndFlush(publication);
    audit.record(Action.DRAFT_DISCARDED, actor, describe(publication) + " descartada");
  }

  private List<HolidayObservation> officialObservations(
      MarketCalendarPublicationEntity publication) {
    Market market = publication.marketValue();
    Map<LocalDate, PublicationDay> listed =
        publication.getDays().stream()
            .collect(Collectors.toMap(PublicationDay::getHolidayDate, d -> d));
    List<HolidayObservation> result = new ArrayList<>();
    LocalDate end = LocalDate.of(publication.year(), 12, 31);
    for (LocalDate day = LocalDate.of(publication.year(), 1, 1);
        !day.isAfter(end);
        day = day.plusDays(1)) {
      if (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
        continue;
      }
      PublicationDay closed = listed.get(day);
      if (closed == null) {
        // Lista completa: un día hábil que no aparece es una sesión según la bolsa.
        result.add(HolidayObservation.open(market, day, HolidaySource.BMV_OFFICIAL));
      } else {
        result.add(
            new HolidayObservation(
                market,
                day,
                HolidaySource.BMV_OFFICIAL,
                closed.getEarlyClose() == null ? HolidayVerdict.CLOSED : HolidayVerdict.EARLY_CLOSE,
                closed.getEarlyClose(),
                closed.getName()));
      }
    }
    return result;
  }

  private MarketCalendarPublicationEntity loadForChange(
      Market market, UUID publicationId, long expectedVersion) {
    MarketCalendarPublicationEntity publication = load(market, publicationId);
    if (publication.getRowVersion() != expectedVersion) {
      throw new CalendarVersionMismatchException(publication.getRowVersion());
    }
    return publication;
  }

  private MarketCalendarPublicationEntity load(Market market, UUID publicationId) {
    return publications
        .findByIdAndMarket(publicationId, market.name())
        .orElseThrow(
            () ->
                new CalendarPublicationNotFoundException(
                    "No existe la publicación " + publicationId + " en " + market));
  }

  private OfficialCalendarPublicationResponse view(MarketCalendarPublicationEntity publication) {
    return CalendarAdminMapper.toResponse(publication, preview.of(publication));
  }

  private LocalDate today(Market market) {
    return LocalDate.now(clock.withZone(market.zone()));
  }

  private static String describe(MarketCalendarPublicationEntity p) {
    return "Calendario oficial " + p.getMarket() + " " + p.year() + " v" + p.getVersion();
  }
}
