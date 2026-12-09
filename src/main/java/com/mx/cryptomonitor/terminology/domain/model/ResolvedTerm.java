package com.mx.cryptomonitor.terminology.domain.model;

/**
 * Variante elegida para un concepto. {@code fellBackToDefaultLocale} indica que no había variante
 * utilizable en el idioma pedido y se usó {@link TermLocale#FALLBACK}: es un término faltante.
 */
public record ResolvedTerm(
    Concept concept, ConceptVariant variant, boolean fellBackToDefaultLocale) {}
