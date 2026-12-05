package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Arrays;
import java.util.Optional;

/** Dominio funcional de la pantalla que pide los términos (FDR-01). */
public enum TermDomain {
  PORTFOLIO("portfolio"),
  TRANSACTIONS("transactions"),
  REPORTING("reporting");

  private final String wire;

  TermDomain(String wire) {
    this.wire = wire;
  }

  public String wire() {
    return wire;
  }

  public static Optional<TermDomain> fromWire(String value) {
    return Arrays.stream(values()).filter(v -> v.wire.equals(value)).findFirst();
  }
}
