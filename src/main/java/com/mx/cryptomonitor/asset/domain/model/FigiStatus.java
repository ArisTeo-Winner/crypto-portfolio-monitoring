package com.mx.cryptomonitor.asset.domain.model;

/** Estado de la resolución del FIGI de un listado (ADR-0040 F2). */
public enum FigiStatus {
  /** Aún no se intenta, o el último intento falló por un error del proveedor. */
  PENDING,
  RESOLVED,
  /** Ningún proveedor lo conoce; se reintenta con espera creciente. */
  UNRESOLVED
}
