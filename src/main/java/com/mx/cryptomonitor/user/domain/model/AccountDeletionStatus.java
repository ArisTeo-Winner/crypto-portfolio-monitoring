package com.mx.cryptomonitor.user.domain.model;

/**
 * Estados persistidos de una solicitud de eliminación (ADR-0058 D1). {@code CHALLENGE_SENT} no se
 * persiste: vive solo en Redis mientras el código está vigente.
 */
public enum AccountDeletionStatus {
  DELETION_PENDING,
  CANCELLED,
  ERASING,
  ERASED
}
