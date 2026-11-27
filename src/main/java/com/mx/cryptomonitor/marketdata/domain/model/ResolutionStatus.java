package com.mx.cryptomonitor.marketdata.domain.model;

/** Resultado de conciliar la evidencia de un día (ADR-0042 D3). */
public enum ResolutionStatus {
  /** Ajuste manual de un día (R1). */
  OVERRIDE,
  /** Calendario oficial (R3) o dos fuentes independientes de acuerdo (R4). */
  CONFIRMED,
  /** Un solo testigo sin contradicción (R5): se aplica y se re-evalúa con más evidencia. */
  PROVISIONAL,
  /** Las fuentes no se ponen de acuerdo y nadie puede decidir (R6): no se aplica. */
  DISPUTED,
  /** Día con sesión normal. */
  SESSION
}
