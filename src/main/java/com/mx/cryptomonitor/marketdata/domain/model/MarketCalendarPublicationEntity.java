package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationStateException;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Publicación del calendario oficial de un mercado para un año (ADR-0043 D1). Un borrador es
 * editable; una vez publicada, solo puede pasar a reemplazada o retirada, nunca modificarse ni
 * borrarse. Las transiciones viven aquí para que ningún servicio pueda saltárselas.
 */
@Entity
@Table(name = "market_calendar_publication")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MarketCalendarPublicationEntity {

  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @Column(name = "market", nullable = false, length = 16, updatable = false)
  private String market;

  @Column(name = "calendar_year", nullable = false, updatable = false)
  private short calendarYear;

  @Column(name = "version", nullable = false, updatable = false)
  private int version;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 16)
  private OfficialCalendarStatus status;

  @Column(name = "source_url", nullable = false, length = 512)
  private String sourceUrl;

  @Column(name = "source_captured_at", nullable = false)
  private LocalDate sourceCapturedAt;

  @Column(name = "evidence_sha256", length = 64)
  private String evidenceSha256;

  @Column(name = "notes", length = 500)
  private String notes;

  @Column(name = "created_by", nullable = false, updatable = false)
  private UUID createdBy;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "published_by")
  private UUID publishedBy;

  @Column(name = "published_at")
  private Instant publishedAt;

  @Column(name = "closed_by")
  private UUID closedBy;

  @Column(name = "closed_at")
  private Instant closedAt;

  @Column(name = "close_reason", length = 500)
  private String closeReason;

  @Column(name = "supersedes_id")
  private UUID supersedesId;

  @Column(name = "idempotency_key", length = 80, updatable = false)
  private String idempotencyKey;

  @Version
  @Column(name = "row_version", nullable = false)
  private Long rowVersion;

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(
      name = "market_calendar_publication_day",
      joinColumns = @JoinColumn(name = "publication_id"))
  private Set<PublicationDay> days = new HashSet<>();

  public static MarketCalendarPublicationEntity draft(
      Market market,
      int year,
      int version,
      OfficialCalendarDraft draft,
      UUID createdBy,
      Instant now,
      String idempotencyKey) {
    MarketCalendarPublicationEntity publication = new MarketCalendarPublicationEntity();
    publication.id = UUID.randomUUID();
    publication.market = market.name();
    publication.calendarYear = (short) year;
    publication.version = version;
    publication.status = OfficialCalendarStatus.DRAFT;
    publication.createdBy = createdBy;
    publication.createdAt = now;
    publication.idempotencyKey = idempotencyKey;
    publication.copy(draft);
    return publication;
  }

  public void reviseDraft(OfficialCalendarDraft draft) {
    requireStatus(OfficialCalendarStatus.DRAFT, "editar");
    copy(draft);
  }

  public void publish(UUID actor, Instant now, UUID supersedes) {
    requireStatus(OfficialCalendarStatus.DRAFT, "publicar");
    status = OfficialCalendarStatus.PUBLISHED;
    publishedBy = actor;
    publishedAt = now;
    supersedesId = supersedes;
  }

  public void supersede(UUID actor, Instant now) {
    requireStatus(OfficialCalendarStatus.PUBLISHED, "reemplazar");
    close(OfficialCalendarStatus.SUPERSEDED, actor, now, "Reemplazada por una versión nueva");
  }

  public void withdraw(UUID actor, Instant now, String reason) {
    requireStatus(OfficialCalendarStatus.PUBLISHED, "retirar");
    close(OfficialCalendarStatus.WITHDRAWN, actor, now, reason);
  }

  public void discard(UUID actor, Instant now) {
    requireStatus(OfficialCalendarStatus.DRAFT, "descartar");
    close(OfficialCalendarStatus.DISCARDED, actor, now, "Borrador descartado");
  }

  public Market marketValue() {
    return Market.valueOf(market);
  }

  public int year() {
    return calendarYear;
  }

  public List<PublicationDay> sortedDays() {
    return days.stream().sorted(Comparator.comparing(PublicationDay::getHolidayDate)).toList();
  }

  private void close(OfficialCalendarStatus target, UUID actor, Instant now, String reason) {
    status = target;
    closedBy = actor;
    closedAt = now;
    closeReason = reason;
  }

  private void copy(OfficialCalendarDraft draft) {
    sourceUrl = draft.sourceUrl().trim();
    sourceCapturedAt = draft.sourceCapturedAt();
    evidenceSha256 = draft.evidenceSha256();
    notes = draft.notes();
    days.clear();
    draft
        .holidays()
        .forEach(d -> days.add(new PublicationDay(d.date(), d.name().trim(), d.earlyClose())));
  }

  private void requireStatus(OfficialCalendarStatus expected, String action) {
    if (status != expected) {
      throw new CalendarPublicationStateException(
          "No se puede " + action + " una publicación en estado " + status);
    }
  }
}
