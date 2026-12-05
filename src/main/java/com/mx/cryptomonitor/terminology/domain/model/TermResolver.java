package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Resolución contextual determinista (ADR-0049 D3): la variante más específica del idioma pedido
 * que no contenga términos prohibidos; si no hay, la de {@link TermLocale#FALLBACK}. Nunca inventa
 * un texto: si no hay variante utilizable devuelve vacío y el concepto no se sirve.
 */
public final class TermResolver {

  private TermResolver() {}

  public static Optional<ResolvedTerm> resolve(
      Concept concept, TermContext context, List<ForbiddenTerm> forbiddenTerms) {
    Optional<ConceptVariant> requested =
        pick(concept, context, context.locale(), forbiddenTerms);
    if (requested.isPresent()) {
      return requested.map(variant -> new ResolvedTerm(concept, variant, false));
    }
    if (context.locale() == TermLocale.FALLBACK) {
      return Optional.empty();
    }
    return pick(concept, context, TermLocale.FALLBACK, forbiddenTerms)
        .map(variant -> new ResolvedTerm(concept, variant, true));
  }

  private static Optional<ConceptVariant> pick(
      Concept concept, TermContext context, TermLocale locale, List<ForbiddenTerm> forbiddenTerms) {
    return concept.variants().stream()
        .filter(variant -> variant.locale() == locale && variant.matches(context))
        .filter(variant -> !isForbidden(concept.id(), variant, locale, context, forbiddenTerms))
        .max(Comparator.comparingInt(ConceptVariant::specificity));
  }

  private static boolean isForbidden(
      String conceptId,
      ConceptVariant variant,
      TermLocale locale,
      TermContext context,
      List<ForbiddenTerm> forbiddenTerms) {
    return forbiddenTerms.stream()
        .anyMatch(
            forbidden ->
                forbidden.appliesTo(conceptId, locale, context.region())
                    && forbidden.foundIn(variant));
  }
}
