package com.mx.cryptomonitor.transaction.domain.friction;

/** Por qué una operación quedó en {@link ReviewStatus#REQUIERE_REVISION}. */
public enum ReviewReason {
  /**
   * IVA capturado en una operación fuera de México (moneda distinta de MXN). Lo normal es que una
   * orden ejecutada en EUA no lleve IVA; se acepta porque manda el comprobante, pero se avisa.
   */
  IVA_OUTSIDE_MX
}
