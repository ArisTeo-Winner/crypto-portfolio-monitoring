package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Arrays;
import java.util.Optional;

/** Tipo de activo como eje de resolución del término (FDR-01). */
public enum TermAssetClass {
  CRYPTO("crypto"),
  EQUITY("equity"),
  ETF("etf"),
  FIXED_INCOME("fixedIncome");

  private final String wire;

  TermAssetClass(String wire) {
    this.wire = wire;
  }

  public String wire() {
    return wire;
  }

  public static Optional<TermAssetClass> fromWire(String value) {
    return Arrays.stream(values()).filter(v -> v.wire.equals(value)).findFirst();
  }
}
