package com.mx.cryptomonitor.transaction.domain.model;

/** De dónde salió el neto liquidado de una operación (ADR-0045 D1). */
public enum SettledAmountSource {
  /** Leído de un comprobante del broker al importar. */
  BROKER_DOCUMENT,
  /** Capturado por el usuario en el alta o la edición manual. */
  USER_ENTERED
}
