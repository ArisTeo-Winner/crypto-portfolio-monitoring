package com.mx.cryptomonitor.terminology.domain.model;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Término que no debe mostrarse en un idioma, opcionalmente solo en una región o en un concepto. Se
 * compara la palabra completa, sin distinguir mayúsculas ni acentos: "Cártera" también cuenta.
 */
public final class ForbiddenTerm {

  private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");

  private final TermLocale locale;
  private final String region;
  private final String conceptId;
  private final String term;
  private final ForbiddenScope scope;
  private final Pattern pattern;

  public ForbiddenTerm(
      TermLocale locale, String region, String conceptId, String term, ForbiddenScope scope) {
    this.locale = Objects.requireNonNull(locale, "locale");
    this.region = region;
    this.conceptId = conceptId;
    this.term = Objects.requireNonNull(term, "term");
    this.scope = Objects.requireNonNull(scope, "scope");
    this.pattern =
        Pattern.compile(
            "(?<![\\p{L}\\p{N}])" + Pattern.quote(normalize(term)) + "(?![\\p{L}\\p{N}])");
  }

  public boolean appliesTo(String candidateConceptId, TermLocale candidateLocale, String region) {
    return locale == candidateLocale
        && (this.region == null || this.region.equals(region))
        && (conceptId == null || conceptId.equals(candidateConceptId));
  }

  public boolean foundIn(ConceptVariant variant) {
    Stream<String> texts =
        scope == ForbiddenScope.LABEL_ONLY
            ? Stream.of(variant.label(), variant.shortLabel())
            : Stream.of(variant.label(), variant.shortLabel(), variant.definition());
    return texts.filter(Objects::nonNull).anyMatch(text -> pattern.matcher(normalize(text)).find());
  }

  static String normalize(String text) {
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    return COMBINING_MARKS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
  }

  public TermLocale locale() {
    return locale;
  }

  public String region() {
    return region;
  }

  public String conceptId() {
    return conceptId;
  }

  public String term() {
    return term;
  }

  public ForbiddenScope scope() {
    return scope;
  }
}
