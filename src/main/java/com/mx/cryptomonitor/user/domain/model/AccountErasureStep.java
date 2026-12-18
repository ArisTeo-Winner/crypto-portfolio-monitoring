package com.mx.cryptomonitor.user.domain.model;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/**
 * Un módulo confirmó que borró los datos del usuario (ADR-0058 D4 paso 3). La llave {@code
 * (request_id, module)} vuelve idempotente la entrega "al menos una vez" del evento.
 */
@Entity
@Table(name = "account_erasure_step")
@IdClass(AccountErasureStep.Key.class)
public class AccountErasureStep {

  public static final String DONE = "DONE";

  @Id
  @Column(name = "request_id", nullable = false, updatable = false)
  private UUID requestId;

  @Id
  @Column(name = "module", nullable = false, length = 40, updatable = false)
  private String module;

  @Column(name = "status", nullable = false, length = 20)
  private String status;

  @Column(name = "erased_at")
  private Instant erasedAt;

  protected AccountErasureStep() {}

  public static AccountErasureStep done(UUID requestId, String module, Instant erasedAt) {
    AccountErasureStep step = new AccountErasureStep();
    step.requestId = Objects.requireNonNull(requestId, "requestId");
    step.module = Objects.requireNonNull(module, "module");
    step.status = DONE;
    step.erasedAt = erasedAt;
    return step;
  }

  public UUID getRequestId() {
    return requestId;
  }

  public String getModule() {
    return module;
  }

  public String getStatus() {
    return status;
  }

  public Instant getErasedAt() {
    return erasedAt;
  }

  public static class Key implements Serializable {
    private UUID requestId;
    private String module;

    public Key() {}

    public Key(UUID requestId, String module) {
      this.requestId = requestId;
      this.module = module;
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof Key key
          && Objects.equals(requestId, key.requestId)
          && Objects.equals(module, key.module);
    }

    @Override
    public int hashCode() {
      return Objects.hash(requestId, module);
    }
  }
}
