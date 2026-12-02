package com.mx.cryptomonitor.ratebook.api;

import java.util.Locale;
import java.util.Optional;

/** Tipo de catálogo del tarifario (ADR-0047 D1). */
public enum RatebookKind {
  /** Reglas fiscales por jurisdicción (IVA, ISR, retenciones). */
  TAX_RULES("tax-rules"),
  /** Tarifas de un broker por plan, mercado y componente. */
  BROKER_FEES("broker-fees");

  private final String path;

  RatebookKind(String path) {
    this.path = path;
  }

  /** Segmento de URL de la API de administración ({@code tax-rules}, {@code broker-fees}). */
  public String path() {
    return path;
  }

  public static Optional<RatebookKind> fromPath(String raw) {
    if (raw == null) {
      return Optional.empty();
    }
    String normalized = raw.trim().toLowerCase(Locale.ROOT);
    for (RatebookKind kind : values()) {
      if (kind.path.equals(normalized)) {
        return Optional.of(kind);
      }
    }
    return Optional.empty();
  }
}
