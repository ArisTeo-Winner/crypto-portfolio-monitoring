package com.mx.cryptomonitor.user.domain.model;

/**
 * Estado de la cuenta frente a su eliminación (ADR-0058 D1). Solo {@code ACTIVE} puede iniciar
 * sesión; {@code DELETION_PENDING} responde 403 en el login para poder cancelar por correo.
 */
public enum UserStatus {
  ACTIVE,
  DELETION_PENDING,
  ERASING,
  ERASED
}
