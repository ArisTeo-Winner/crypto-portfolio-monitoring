package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Arrays;
import java.util.Optional;

/**
 * Nivel del inversor. En v1 el contexto solo admite {@link #DEFAULT}; los demás quedan listos para
 * FDR-07 (P1) sin cambiar el contrato. Una variante sin nivel aplica a cualquiera.
 */
public enum InvestorLevel {
  DEFAULT("default"),
  BEGINNER("beginner"),
  INTERMEDIATE("intermediate"),
  ADVANCED("advanced"),
  PROFESSIONAL("professional");

  private final String wire;

  InvestorLevel(String wire) {
    this.wire = wire;
  }

  public String wire() {
    return wire;
  }

  public static Optional<InvestorLevel> fromWire(String value) {
    return Arrays.stream(values()).filter(v -> v.wire.equals(value)).findFirst();
  }
}
