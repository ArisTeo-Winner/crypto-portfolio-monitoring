package com.mx.cryptomonitor.terminology.domain.model;

/**
 * Dónde se busca un término prohibido. {@code LABEL_ONLY} existe porque "costo promedio" está
 * prohibido como nombre de una cifra, pero es correcto dentro de la definición que explica el
 * método (glosario v0.1 §1.2).
 */
public enum ForbiddenScope {
  ALL_TEXT,
  LABEL_ONLY
}
