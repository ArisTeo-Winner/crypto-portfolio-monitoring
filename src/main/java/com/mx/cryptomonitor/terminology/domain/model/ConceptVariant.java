package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Objects;

/**
 * Texto de un concepto para un idioma y, opcionalmente, una región, un tipo de activo, un dominio y
 * un nivel. Un eje {@code null} aplica a cualquier valor del contexto.
 */
public record ConceptVariant(
    TermLocale locale,
    String region,
    TermAssetClass assetClass,
    TermDomain domain,
    InvestorLevel level,
    String label,
    String shortLabel,
    String definition) {

  // Pesos por orden de especificidad del PRD (R2): nivel > assetClass > dominio > región. Cada
  // combinación de ejes da un puntaje distinto, así que nunca hay empate (ADR-0049 D3).
  private static final int LEVEL_WEIGHT = 8;
  private static final int ASSET_CLASS_WEIGHT = 4;
  private static final int DOMAIN_WEIGHT = 2;
  private static final int REGION_WEIGHT = 1;

  public ConceptVariant {
    Objects.requireNonNull(locale, "locale");
    Objects.requireNonNull(label, "label");
    Objects.requireNonNull(definition, "definition");
  }

  public boolean matches(TermContext context) {
    return (region == null || region.equals(context.region()))
        && (assetClass == null || assetClass == context.assetClass())
        && (domain == null || domain == context.domain())
        && (level == null || level == context.level());
  }

  public int specificity() {
    return (level != null ? LEVEL_WEIGHT : 0)
        + (assetClass != null ? ASSET_CLASS_WEIGHT : 0)
        + (domain != null ? DOMAIN_WEIGHT : 0)
        + (region != null ? REGION_WEIGHT : 0);
  }

  public boolean isBase() {
    return specificity() == 0;
  }
}
