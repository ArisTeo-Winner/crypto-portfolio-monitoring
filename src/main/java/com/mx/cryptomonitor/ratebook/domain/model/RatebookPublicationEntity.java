package com.mx.cryptomonitor.ratebook.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.ListIndexBase;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookStateException;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Status;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Una versión del tarifario de un ámbito (ADR-0047 D1). Un borrador es editable; publicada, solo
 * puede pasar a reemplazada o retirada, nunca modificarse ni borrarse. Las transiciones viven aquí
 * para que ningún servicio pueda saltárselas.
 *
 * <p>Esquema propio {@code ratebook} (D0, Regla 2): ninguna otra tabla del sistema la referencia.
 */
@Entity
@Table(schema = "ratebook", name = "publication")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RatebookPublicationEntity {

  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @Enumerated(EnumType.STRING)
  @Column(name = "kind", nullable = false, length = 16, updatable = false)
  private RatebookKind kind;

  @Column(name = "scope_key", nullable = false, length = 64, updatable = false)
  private String scopeKey;

  @Column(name = "version", nullable = false, updatable = false)
  private int version;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 16)
  private Status status;

  @Column(name = "source_reference", nullable = false, length = 300)
  private String sourceReference;

  @Column(name = "source_url", nullable = false, length = 512)
  private String sourceUrl;

  @Column(name = "source_captured_at", nullable = false)
  private LocalDate sourceCapturedAt;

  @Column(name = "evidence_sha256", length = 64)
  private String evidenceSha256;

  @Column(name = "retroactive_reason", length = 500)
  private String retroactiveReason;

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
      schema = "ratebook",
      name = "tax_rule",
      joinColumns = @JoinColumn(name = "publication_id"))
  @OrderColumn(name = "line_no")
  @ListIndexBase(1)
  private List<TaxRuleLine> taxRules = new ArrayList<>();

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(
      schema = "ratebook",
      name = "fee_rule",
      joinColumns = @JoinColumn(name = "publication_id"))
  @OrderColumn(name = "line_no")
  @ListIndexBase(1)
  private List<FeeRuleLine> feeRules = new ArrayList<>();

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(
      schema = "ratebook",
      name = "plan",
      joinColumns = @JoinColumn(name = "publication_id"))
  @OrderColumn(name = "line_no")
  @ListIndexBase(1)
  private List<PlanLine> plans = new ArrayList<>();

  public static RatebookPublicationEntity draft(
      RatebookKind kind,
      String scopeKey,
      int version,
      RatebookDraft draft,
      UUID createdBy,
      Instant now,
      String idempotencyKey) {
    RatebookPublicationEntity publication = new RatebookPublicationEntity();
    publication.id = UUID.randomUUID();
    publication.kind = kind;
    publication.scopeKey = scopeKey;
    publication.version = version;
    publication.status = Status.DRAFT;
    publication.createdBy = createdBy;
    publication.createdAt = now;
    publication.idempotencyKey = idempotencyKey;
    publication.copy(draft);
    return publication;
  }

  public void reviseDraft(RatebookDraft draft) {
    requireStatus(Status.DRAFT, "editar");
    copy(draft);
  }

  public void publish(UUID actor, Instant now, UUID supersedes) {
    requireStatus(Status.DRAFT, "publicar");
    status = Status.PUBLISHED;
    publishedBy = actor;
    publishedAt = now;
    supersedesId = supersedes;
  }

  public void supersede(UUID actor, Instant now) {
    requireStatus(Status.PUBLISHED, "reemplazar");
    close(Status.SUPERSEDED, actor, now, "Reemplazada por una versión nueva");
  }

  public void withdraw(UUID actor, Instant now, String reason) {
    requireStatus(Status.PUBLISHED, "retirar");
    close(Status.WITHDRAWN, actor, now, reason.trim());
  }

  public void discard(UUID actor, Instant now) {
    requireStatus(Status.DRAFT, "descartar");
    close(Status.DISCARDED, actor, now, "Borrador descartado");
  }

  /** Las líneas como borrador, para revalidar al publicar o copiarlas a una versión nueva. */
  public RatebookDraft asDraft() {
    return new RatebookDraft(
        sourceReference,
        sourceUrl,
        sourceCapturedAt,
        evidenceSha256,
        notes,
        retroactiveReason,
        taxRules,
        feeRules,
        plans);
  }

  private void close(Status target, UUID actor, Instant now, String reason) {
    status = target;
    closedBy = actor;
    closedAt = now;
    closeReason = reason;
  }

  private void copy(RatebookDraft draft) {
    sourceReference = draft.sourceReference().trim();
    sourceUrl = draft.sourceUrl().trim();
    sourceCapturedAt = draft.sourceCapturedAt();
    evidenceSha256 = draft.evidenceSha256();
    notes = blankToNull(draft.notes());
    retroactiveReason = blankToNull(draft.retroactiveReason());
    taxRules.clear();
    taxRules.addAll(draft.taxRules());
    feeRules.clear();
    feeRules.addAll(draft.feeRules());
    plans.clear();
    plans.addAll(draft.plans());
  }

  private void requireStatus(Status expected, String action) {
    if (status != expected) {
      throw new RatebookStateException(
          "No se puede " + action + " una publicación en estado " + status);
    }
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
