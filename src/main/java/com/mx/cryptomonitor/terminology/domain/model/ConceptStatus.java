package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Locale;

/** Ciclo de vida de un concepto (ADR-0049 D2). */
public enum ConceptStatus {
  DRAFT,
  APPROVED,
  DEPRECATED,
  RETIRED;

  /** Un concepto obsoleto se sigue sirviendo hasta retirarlo, para no romper pantallas. */
  public boolean servable() {
    return this == APPROVED || this == DEPRECATED;
  }

  public String wire() {
    return name().toLowerCase(Locale.ROOT);
  }
}
