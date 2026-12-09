package com.mx.cryptomonitor.ratebook.application.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.api.RatebookPublishedEvent;
import com.mx.cryptomonitor.ratebook.api.RatebookWithdrawnEvent;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookCommandResult;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookOverviewResponse;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookPublicationResponse;
import com.mx.cryptomonitor.ratebook.application.port.in.RatebookAdminUseCase;
import com.mx.cryptomonitor.ratebook.application.port.out.RatebookAuditPort;
import com.mx.cryptomonitor.ratebook.application.port.out.RatebookAuditPort.Action;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookApprovalRequiredException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookNotFoundException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookVersionMismatchException;
import com.mx.cryptomonitor.ratebook.domain.model.RateUsageEntity;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Status;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookDiff;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookDraft;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookPublicationEntity;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookRules;
import com.mx.cryptomonitor.ratebook.domain.repository.RateUsageRepository;
import com.mx.cryptomonitor.ratebook.domain.repository.RatebookPublicationRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Publicación administrada del tarifario (ADR-0047 D3–D5). Publicar cierra la versión vigente,
 * activa la nueva y deja en el outbox, en la misma transacción, el evento y la auditoría (D0, Regla
 * 3): si algo falla, no queda nada a medias.
 */
@Service
@Slf4j
public class RatebookPublicationService implements RatebookAdminUseCase {

  // Las vigencias se capturan como fechas de calendario mexicano.
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("America/Mexico_City");

  private final RatebookPublicationRepository publications;
  private final RateUsageRepository usage;
  private final RatebookSourcePolicy sources;
  private final RatebookAuditPort audit;
  private final ApplicationEventPublisher events;
  private final Clock clock;
  private final boolean requireSecondApprover;

  public RatebookPublicationService(
      RatebookPublicationRepository publications,
      RateUsageRepository usage,
      RatebookSourcePolicy sources,
      RatebookAuditPort audit,
      ApplicationEventPublisher events,
      Clock clock,
      @Value("${ratebook.publication.require-second-approver:false}")
          boolean requireSecondApprover) {
    this.publications = publications;
    this.usage = usage;
    this.sources = sources;
    this.audit = audit;
    this.events = events;
    this.clock = clock;
    this.requireSecondApprover = requireSecondApprover;
  }

  @Override
  @Transactional(readOnly = true)
  public RatebookOverviewResponse overview(RatebookKind kind, String scope) {
    List<RatebookPublicationEntity> all =
        publications.findByKindAndScopeKeyOrderByVersionDesc(kind, scope);
    return new RatebookOverviewResponse(
        kind,
        scope,
        all.stream()
            .filter(p -> p.getStatus() == Status.PUBLISHED)
            .findFirst()
            .map(RatebookViews::toEntry)
            .orElse(null),
        all.stream()
            .filter(p -> p.getStatus() == Status.DRAFT)
            .map(RatebookViews::toEntry)
            .toList(),
        all.stream()
            .filter(p -> p.getStatus() != Status.DRAFT && p.getStatus() != Status.PUBLISHED)
            .map(RatebookViews::toEntry)
            .toList());
  }

  @Override
  @Transactional
  public RatebookCommandResult<RatebookPublicationResponse> createDraft(
      RatebookKind kind, String scope, RatebookDraft draft, UUID actor, String idempotencyKey) {
    Optional<RatebookPublicationEntity> replay =
        publications.findByCreatedByAndIdempotencyKey(actor, idempotencyKey);
    if (replay.isPresent()) {
      return new RatebookCommandResult<>(view(replay.get()), true);
    }
    Optional<RatebookPublicationEntity> current = current(kind, scope);
    RatebookDraft effective = withCurrentLinesIfEmpty(draft, current);
    validate(kind, scope, effective, current);
    int version =
        publications
            .findTopByKindAndScopeKeyOrderByVersionDesc(kind, scope)
            .map(p -> p.getVersion() + 1)
            .orElse(1);
    RatebookPublicationEntity publication =
        publications.saveAndFlush(
            RatebookPublicationEntity.draft(
                kind, scope, version, effective, actor, clock.instant(), idempotencyKey));
    audit.record(
        Action.DRAFT_CREATED, actor, describe(publication) + " creada; " + lines(publication));
    return new RatebookCommandResult<>(view(publication), false);
  }

  @Override
  @Transactional(readOnly = true)
  public RatebookPublicationResponse get(RatebookKind kind, String scope, UUID publicationId) {
    return view(load(kind, scope, publicationId));
  }

  @Override
  @Transactional
  public RatebookPublicationResponse reviseDraft(
      RatebookKind kind,
      String scope,
      UUID publicationId,
      long expectedVersion,
      RatebookDraft draft,
      UUID actor) {
    RatebookPublicationEntity publication =
        loadForChange(kind, scope, publicationId, expectedVersion);
    Optional<RatebookPublicationEntity> current = current(kind, scope);
    RatebookDraft effective = withCurrentLinesIfEmpty(draft, current);
    validate(kind, scope, effective, current);
    publication.reviseDraft(effective);
    publications.saveAndFlush(publication);
    audit.record(
        Action.DRAFT_UPDATED, actor, describe(publication) + " editada; " + lines(publication));
    return view(publication);
  }

  @Override
  @Transactional
  public RatebookPublicationResponse publish(
      RatebookKind kind, String scope, UUID publicationId, long expectedVersion, UUID actor) {
    RatebookPublicationEntity publication =
        loadForChange(kind, scope, publicationId, expectedVersion);
    if (requireSecondApprover && publication.getCreatedBy().equals(actor)) {
      throw new RatebookApprovalRequiredException(
          "Con cuatro ojos activo, otro administrador debe publicar este borrador");
    }
    Optional<RatebookPublicationEntity> current = current(kind, scope);
    // Se revalida al publicar: la vigente pudo cambiar desde el borrador (o es la carga inicial).
    RatebookDiff diff = validate(kind, scope, publication.asDraft(), current);

    // La vigente se cierra y se escribe primero: el índice único admite una sola publicada.
    current.ifPresent(
        c -> {
          c.supersede(actor, clock.instant());
          publications.saveAndFlush(c);
        });
    UUID supersededId = current.map(RatebookPublicationEntity::getId).orElse(null);
    publication.publish(actor, clock.instant(), supersededId);
    publications.saveAndFlush(publication);

    // Outbox: el evento queda guardado con este commit y se entrega después (D0, Regla 3).
    events.publishEvent(
        new RatebookPublishedEvent(
            UUID.randomUUID(),
            clock.instant(),
            RatebookPublishedEvent.CURRENT_SCHEMA_VERSION,
            publication.getId(),
            kind,
            scope,
            publication.getVersion(),
            supersededId));
    audit.record(
        Action.PUBLISHED,
        actor,
        describe(publication)
            + " publicada"
            + current.map(c -> " (reemplaza v" + c.getVersion() + ")").orElse("")
            + "; +"
            + diff.added().size()
            + " -"
            + diff.removed().size()
            + (diff.retroactive() ? "; RETROACTIVA: " + publication.getRetroactiveReason() : ""));
    log.info("Tarifario {} publicado por {}", describe(publication), actor);
    return view(publication);
  }

  @Override
  @Transactional
  public RatebookPublicationResponse withdraw(
      RatebookKind kind,
      String scope,
      UUID publicationId,
      long expectedVersion,
      String reason,
      UUID actor) {
    RatebookRules.validateReason(reason);
    RatebookPublicationEntity publication =
        loadForChange(kind, scope, publicationId, expectedVersion);
    publication.withdraw(actor, clock.instant(), reason);
    publications.saveAndFlush(publication);
    events.publishEvent(
        new RatebookWithdrawnEvent(
            UUID.randomUUID(),
            clock.instant(),
            RatebookWithdrawnEvent.CURRENT_SCHEMA_VERSION,
            publication.getId(),
            kind,
            scope,
            publication.getVersion()));
    audit.record(Action.WITHDRAWN, actor, describe(publication) + " retirada: " + reason.trim());
    return view(publication);
  }

  @Override
  @Transactional
  public void discardDraft(
      RatebookKind kind, String scope, UUID publicationId, long expectedVersion, UUID actor) {
    RatebookPublicationEntity publication =
        loadForChange(kind, scope, publicationId, expectedVersion);
    publication.discard(actor, clock.instant());
    publications.saveAndFlush(publication);
    audit.record(Action.DRAFT_DISCARDED, actor, describe(publication) + " descartada");
  }

  // ── Apoyo ───────────────────────────────────────────────────────────────────

  private RatebookDiff validate(
      RatebookKind kind,
      String scope,
      RatebookDraft draft,
      Optional<RatebookPublicationEntity> current) {
    RatebookDiff diff = diffAgainst(current, draft);
    RatebookRules.validate(kind, scope, draft, today(), sources.domainsFor(kind, scope), diff);
    return diff;
  }

  private RatebookDiff diffAgainst(
      Optional<RatebookPublicationEntity> current, RatebookDraft draft) {
    return RatebookDiff.between(
        current.map(RatebookPublicationEntity::getTaxRules).orElse(List.of()),
        current.map(RatebookPublicationEntity::getFeeRules).orElse(List.of()),
        draft.taxRules(),
        draft.feeRules(),
        today());
  }

  private static RatebookDraft withCurrentLinesIfEmpty(
      RatebookDraft draft, Optional<RatebookPublicationEntity> current) {
    if (!draft.hasNoLines() || current.isEmpty()) {
      return draft;
    }
    RatebookPublicationEntity c = current.get();
    return draft.withLinesOf(c.getTaxRules(), c.getFeeRules(), c.getPlans());
  }

  /** La vista previa siempre se calcula contra la vigente de este momento. */
  private RatebookPublicationResponse view(RatebookPublicationEntity publication) {
    Optional<RatebookPublicationEntity> current =
        current(publication.getKind(), publication.getScopeKey())
            .filter(c -> !c.getId().equals(publication.getId()));
    if (publication.getStatus() != Status.DRAFT) {
      return RatebookViews.toResponse(publication, null);
    }
    RatebookDiff diff = diffAgainst(current, publication.asDraft());
    long timesApplied = 0;
    TreeSet<Integer> years = new TreeSet<>();
    if (current.isPresent() && !diff.changedStartedRuleKeys().isEmpty()) {
      for (RateUsageEntity u :
          usage.findByIdPublicationIdAndIdRuleKeyIn(
              current.get().getId(), diff.changedStartedRuleKeys())) {
        timesApplied += u.getUsageCount();
        years.add(u.getId().getAppliedOn().getYear());
      }
    }
    List<String> warnings = new ArrayList<>();
    if (diff.retroactive()) {
      warnings.add(
          "Cambia periodos ya iniciados: no se recalcula nada registrado, pero los cálculos"
              + " futuros de esas fechas usarán la nueva tasa");
    }
    if (current.isEmpty()) {
      warnings.add("No hay versión vigente: esta será la primera publicación del ámbito");
    }
    return RatebookViews.toResponse(
        publication,
        new RatebookPublicationResponse.Preview(
            current.map(RatebookPublicationEntity::getVersion).orElse(null),
            List.copyOf(diff.added()),
            List.copyOf(diff.removed()),
            new RatebookPublicationResponse.Impact(
                diff.retroactive(),
                List.copyOf(diff.changedStartedRuleKeys()),
                timesApplied,
                List.copyOf(years)),
            warnings));
  }

  private Optional<RatebookPublicationEntity> current(RatebookKind kind, String scope) {
    return publications.findByKindAndScopeKeyAndStatus(kind, scope, Status.PUBLISHED);
  }

  private RatebookPublicationEntity loadForChange(
      RatebookKind kind, String scope, UUID publicationId, long expectedVersion) {
    RatebookPublicationEntity publication = load(kind, scope, publicationId);
    long currentVersion = publication.getRowVersion() == null ? 0 : publication.getRowVersion();
    if (currentVersion != expectedVersion) {
      throw new RatebookVersionMismatchException(currentVersion);
    }
    return publication;
  }

  private RatebookPublicationEntity load(RatebookKind kind, String scope, UUID publicationId) {
    return publications
        .findByIdAndKindAndScopeKey(publicationId, kind, scope)
        .orElseThrow(
            () ->
                new RatebookNotFoundException(
                    "No existe la publicación "
                        + publicationId
                        + " en "
                        + kind.path()
                        + "/"
                        + scope));
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(BUSINESS_ZONE));
  }

  private static String describe(RatebookPublicationEntity p) {
    return "Tarifario " + p.getKind().path() + "/" + p.getScopeKey() + " v" + p.getVersion();
  }

  private static String lines(RatebookPublicationEntity p) {
    return p.getTaxRules().size()
        + " reglas fiscales, "
        + p.getFeeRules().size()
        + " componentes de tarifa, "
        + p.getPlans().size()
        + " planes";
  }
}
