package com.mx.cryptomonitor.user.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.mx.cryptomonitor.user.domain.exception.AccountDeletionStateException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Agregado de la eliminación de cuenta (ADR-0058 D1). El estado solo cambia por sus métodos; no hay
 * setters. Nace ya en gracia: el reto previo (código por correo) vive en Redis.
 *
 * <p>Del token de cancelación solo se guarda su HMAC, y se borra al usarlo o al salir de la gracia:
 * un solo uso.
 */
@Entity
@Table(name = "account_deletion_request")
public class AccountDeletionRequest {

  @Id private UUID id;

  @Column(name = "user_id", nullable = false, updatable = false)
  private UUID userId;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 20)
  private AccountDeletionStatus status;

  @Column(name = "channel", nullable = false, length = 10, updatable = false)
  private String channel;

  @Column(name = "locale", nullable = false, length = 5, updatable = false)
  private String locale;

  @Column(name = "requested_at", nullable = false, updatable = false)
  private Instant requestedAt;

  @Column(name = "scheduled_for", nullable = false, updatable = false)
  private Instant scheduledFor;

  @Column(name = "cancelled_at")
  private Instant cancelledAt;

  @Column(name = "erasure_started_at")
  private Instant erasureStartedAt;

  @Column(name = "completed_at")
  private Instant completedAt;

  @Column(name = "cancel_token_hash", length = 64)
  private String cancelTokenHash;

  @Column(name = "dispatched_module", length = 40)
  private String dispatchedModule;

  @Column(name = "dispatched_at")
  private Instant dispatchedAt;

  @Column(name = "dispatch_attempts", nullable = false)
  private int dispatchAttempts;

  @Column(name = "alerted_at")
  private Instant alertedAt;

  @Version private long version;

  protected AccountDeletionRequest() {}

  /** El usuario probó el acceso a su buzón: arranca la gracia. */
  public static AccountDeletionRequest schedule(
      UUID userId, String locale, Instant now, Duration gracePeriod, String cancelTokenHash) {
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(now, "now");
    if (gracePeriod == null || gracePeriod.isNegative() || gracePeriod.isZero()) {
      throw new IllegalArgumentException("gracePeriod must be positive");
    }
    if (cancelTokenHash == null || cancelTokenHash.isBlank()) {
      throw new IllegalArgumentException("cancelTokenHash is required");
    }
    AccountDeletionRequest request = new AccountDeletionRequest();
    request.id = UUID.randomUUID();
    request.userId = userId;
    request.status = AccountDeletionStatus.DELETION_PENDING;
    request.channel = "WEB";
    request.locale = locale;
    request.requestedAt = now;
    request.scheduledFor = now.plus(gracePeriod);
    request.cancelTokenHash = cancelTokenHash;
    return request;
  }

  /** Solo durante la gracia y antes de {@code scheduledFor}. */
  public void cancel(Instant now) {
    if (!isCancellable(now)) {
      throw new AccountDeletionStateException("Deletion request is not cancellable");
    }
    status = AccountDeletionStatus.CANCELLED;
    cancelledAt = now;
    cancelTokenHash = null;
  }

  public boolean isCancellable(Instant now) {
    return status == AccountDeletionStatus.DELETION_PENDING && now.isBefore(scheduledFor);
  }

  /** Vence la gracia: el borrado ya no se puede cancelar (ADR-0058 D4). */
  public void startErasure(Instant now) {
    if (status != AccountDeletionStatus.DELETION_PENDING || now.isBefore(scheduledFor)) {
      throw new AccountDeletionStateException("Grace period has not ended");
    }
    status = AccountDeletionStatus.ERASING;
    erasureStartedAt = now;
    cancelTokenHash = null;
  }

  public void markErased(Instant now) {
    requireErasing();
    status = AccountDeletionStatus.ERASED;
    completedAt = now;
    dispatchedModule = null;
  }

  /**
   * Se pidió a {@code module} que borre lo suyo. Repetirlo con el mismo módulo es un reintento y
   * cuenta; pasar al siguiente reinicia la cuenta.
   */
  public void dispatch(String module, Instant now) {
    requireErasing();
    Objects.requireNonNull(module, "module");
    dispatchAttempts = module.equals(dispatchedModule) ? dispatchAttempts + 1 : 1;
    dispatchedModule = module;
    dispatchedAt = now;
    alertedAt = null;
  }

  /** El módulo pedido no confirmó a tiempo. */
  public boolean isStalled(Instant now, Duration timeout) {
    return status == AccountDeletionStatus.ERASING
        && dispatchedAt != null
        && !now.isBefore(dispatchedAt.plus(timeout));
  }

  /** Agotó los reintentos: se avisa a un administrador una sola vez y queda para revisión. */
  public void markAlerted(Instant now) {
    requireErasing();
    alertedAt = now;
  }

  private void requireErasing() {
    if (status != AccountDeletionStatus.ERASING) {
      throw new AccountDeletionStateException("Erasure has not started");
    }
  }

  public UUID getId() {
    return id;
  }

  public UUID getUserId() {
    return userId;
  }

  public AccountDeletionStatus getStatus() {
    return status;
  }

  public String getLocale() {
    return locale;
  }

  public Instant getRequestedAt() {
    return requestedAt;
  }

  public Instant getScheduledFor() {
    return scheduledFor;
  }

  public Instant getCancelledAt() {
    return cancelledAt;
  }

  public Instant getCompletedAt() {
    return completedAt;
  }

  public String getCancelTokenHash() {
    return cancelTokenHash;
  }

  public Instant getErasureStartedAt() {
    return erasureStartedAt;
  }

  public String getDispatchedModule() {
    return dispatchedModule;
  }

  public Instant getDispatchedAt() {
    return dispatchedAt;
  }

  public int getDispatchAttempts() {
    return dispatchAttempts;
  }

  public Instant getAlertedAt() {
    return alertedAt;
  }

  @Override
  public String toString() {
    return "AccountDeletionRequest[id=" + id + ", status=" + status + "]";
  }
}
