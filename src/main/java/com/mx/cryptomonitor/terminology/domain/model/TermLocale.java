package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Arrays;
import java.util.Optional;

/** Idioma de un término (BCP-47 de idioma, sin región: la región es otro eje, ADR-0049 D3). */
public enum TermLocale {
  ES("es"),
  EN("en");

  /** Idioma de respaldo cuando no hay variante en el idioma pedido (ADR-0049 D3, paso 4). */
  public static final TermLocale FALLBACK = EN;

  private final String wire;

  TermLocale(String wire) {
    this.wire = wire;
  }

  public String wire() {
    return wire;
  }

  public static Optional<TermLocale> fromWire(String value) {
    return Arrays.stream(values()).filter(v -> v.wire.equals(value)).findFirst();
  }
}
