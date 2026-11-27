package com.mx.cryptomonitor.marketdata.domain.model;

/** Lo que una fuente afirma sobre un día de un mercado (ADR-0042 D1). */
public enum HolidayVerdict {
  CLOSED,
  EARLY_CLOSE,
  OPEN;

  public boolean closes() {
    return this != OPEN;
  }
}
