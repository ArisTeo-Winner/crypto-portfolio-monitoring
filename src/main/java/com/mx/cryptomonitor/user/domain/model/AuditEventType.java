package com.mx.cryptomonitor.user.domain.model;

import com.mx.cryptomonitor.shared.event.AuditOutcome;

public enum AuditEventType {
  USER_REGISTER_SUCCESS(AuditOutcome.SUCCESS, true),
  USER_REGISTER_CONFLICT(AuditOutcome.FAILURE, false),
  AUTH_LOGIN_SUCCESS(AuditOutcome.SUCCESS, true),
  AUTH_LOGIN_FAILED(AuditOutcome.FAILURE, false),
  AUTH_LOGOUT_SUCCESS(AuditOutcome.SUCCESS, true),
  AUTH_LOGOUT_FAILED(AuditOutcome.FAILURE, false),
  // ADR-0039: un refresh cada 15 min por sesión es el mayor volumen y poco valor individual.
  TOKEN_REFRESH_SUCCESS(AuditOutcome.SUCCESS, false),
  TOKEN_REFRESH_FAILED(AuditOutcome.FAILURE, false),
  REFRESH_TOKEN_REVOKED(AuditOutcome.SUCCESS, true),
  REFRESH_TOKEN_REVOKE_FAILED(AuditOutcome.FAILURE, false),
  TRANSACTION_CREATE_SUCCESS(AuditOutcome.SUCCESS, true),
  TRANSACTION_CREATE_FAILED(AuditOutcome.FAILURE, false),
  TRANSACTION_UPDATE_SUCCESS(AuditOutcome.SUCCESS, true),
  TRANSACTION_UPDATE_FAILED(AuditOutcome.FAILURE, false),
  TRANSACTION_DELETE_SUCCESS(AuditOutcome.SUCCESS, true),
  TRANSACTION_DELETE_FAILED(AuditOutcome.FAILURE, false),
  // ADR-0043: administración del calendario oficial de mercado.
  MARKET_CALENDAR_DRAFT_CREATED(AuditOutcome.SUCCESS, true),
  MARKET_CALENDAR_DRAFT_UPDATED(AuditOutcome.SUCCESS, true),
  MARKET_CALENDAR_DRAFT_DISCARDED(AuditOutcome.SUCCESS, true),
  MARKET_CALENDAR_PUBLISHED(AuditOutcome.SUCCESS, true),
  MARKET_CALENDAR_WITHDRAWN(AuditOutcome.SUCCESS, true),
  MARKET_CALENDAR_OVERRIDE_CREATED(AuditOutcome.SUCCESS, true),
  MARKET_CALENDAR_OVERRIDE_REVOKED(AuditOutcome.SUCCESS, true),
  MARKET_CALENDAR_ACTION_FAILED(AuditOutcome.FAILURE, false),
  // ADR-0047: administración del tarifario oficial (comisiones, IVA, impuestos).
  RATEBOOK_DRAFT_CREATED(AuditOutcome.SUCCESS, true),
  RATEBOOK_DRAFT_UPDATED(AuditOutcome.SUCCESS, true),
  RATEBOOK_DRAFT_DISCARDED(AuditOutcome.SUCCESS, true),
  RATEBOOK_PUBLISHED(AuditOutcome.SUCCESS, true),
  RATEBOOK_WITHDRAWN(AuditOutcome.SUCCESS, true),
  RATEBOOK_ACTION_FAILED(AuditOutcome.FAILURE, false),
  // ADR-0052: ciclo de vida de espacios de trabajo (portafolios).
  PORTFOLIO_CREATED(AuditOutcome.SUCCESS, true),
  PORTFOLIO_UPDATED(AuditOutcome.SUCCESS, true),
  PORTFOLIO_DELETED(AuditOutcome.SUCCESS, true),
  PORTFOLIO_RESTORED(AuditOutcome.SUCCESS, true),
  PORTFOLIO_ACTION_FAILED(AuditOutcome.FAILURE, false),
  // ADR-0055: recuperación de contraseña por correo.
  PASSWORD_RESET_REQUESTED(AuditOutcome.SUCCESS, true),
  PASSWORD_RESET_SUCCESS(AuditOutcome.SUCCESS, true),
  PASSWORD_RESET_FAILED(AuditOutcome.FAILURE, false),

  PASSWORD_CHANGED(AuditOutcome.SUCCESS, true),
  EMAIL_VERIFIED(AuditOutcome.SUCCESS, true),
  EMAIL_VERIFICATION_FAILED(AuditOutcome.FAILURE, false),
  // ADR-0058: eliminación de cuenta.
  ACCOUNT_DELETION_REQUESTED(AuditOutcome.SUCCESS, true),
  ACCOUNT_DELETION_CODE_FAILED(AuditOutcome.FAILURE, false),
  ACCOUNT_DELETION_CONFIRMED(AuditOutcome.SUCCESS, true),
  ACCOUNT_DELETION_CANCELLED(AuditOutcome.SUCCESS, true),
  ACCOUNT_ERASURE_COMPLETED(AuditOutcome.SUCCESS, true),
  ACCOUNT_ERASURE_FAILED(AuditOutcome.FAILURE, false);

  private final AuditOutcome outcome;
  private final boolean durable;

  AuditEventType(AuditOutcome outcome, boolean durable) {
    this.outcome = outcome;
    this.durable = durable;
  }

  public AuditOutcome outcome() {
    return outcome;
  }

  /**
   * ADR-0039: {@code true} si el evento viaja por el outbox (sin pérdida y solo si el negocio
   * confirmó). Un fallo nunca es durable: la transacción que lo produjo hace rollback y se llevaría
   * la publicación con ella.
   */
  public boolean durable() {
    return durable;
  }
}
