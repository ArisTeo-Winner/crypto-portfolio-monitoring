package com.mx.cryptomonitor.terminology.application.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.terminology.application.dto.response.ConceptDetailResponse;
import com.mx.cryptomonitor.terminology.application.dto.response.TerminologyBundleResponse;
import com.mx.cryptomonitor.terminology.application.port.in.GetConceptUseCase;
import com.mx.cryptomonitor.terminology.application.port.in.GetTerminologyBundleUseCase;
import com.mx.cryptomonitor.terminology.domain.exception.InvalidTerminologyConceptIdException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptNotFoundException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptRetiredException;
import com.mx.cryptomonitor.terminology.domain.model.Concept;
import com.mx.cryptomonitor.terminology.domain.model.ConceptStatus;
import com.mx.cryptomonitor.terminology.domain.model.ConceptVariant;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenScope;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenTerm;
import com.mx.cryptomonitor.terminology.domain.model.ResolvedTerm;
import com.mx.cryptomonitor.terminology.domain.model.TermContext;
import com.mx.cryptomonitor.terminology.domain.model.TermResolver;
import com.mx.cryptomonitor.terminology.domain.model.TerminologyCatalog;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Casos de uso de lectura de terminología (FDR-01, FDR-03). */
@Service
@Slf4j
@RequiredArgsConstructor
public class TerminologyQueryService implements GetTerminologyBundleUseCase, GetConceptUseCase {

  private static final Pattern CONCEPT_ID = Pattern.compile("^fin(\\.[a-z][A-Za-z]*)+$");
  private static final int MAX_CONCEPT_ID_LENGTH = 100;

  private final TerminologyCatalogService catalogService;
  private final MeterRegistry meterRegistry;

  @Override
  public TerminologyBundleResponse bundle(TermContext context) {
    TerminologyCatalog catalog = catalogService.current();
    Map<String, TerminologyBundleResponse.Term> terms = new LinkedHashMap<>();
    for (Concept concept : catalog.concepts().values()) {
      if (!concept.status().servable()) {
        continue;
      }
      Optional<ResolvedTerm> resolved =
          TermResolver.resolve(concept, context, catalog.forbiddenTerms());
      if (resolved.isEmpty()) {
        // Sin variante utilizable ni en el idioma de respaldo: se omite antes que mostrar el ID.
        log.error("Terminología: el concepto {} no tiene variante utilizable", concept.id());
        count("terminology.term.unresolved", concept.id(), context);
        continue;
      }
      if (resolved.get().fellBackToDefaultLocale()) {
        count("terminology.term.fallback", concept.id(), context);
      }
      terms.put(concept.id(), toTerm(resolved.get()));
    }
    return new TerminologyBundleResponse(catalog.version().toString(), toContext(context), terms);
  }

  @Override
  public ConceptDetailResponse concept(String conceptId) {
    if (conceptId == null
        || conceptId.length() > MAX_CONCEPT_ID_LENGTH
        || !CONCEPT_ID.matcher(conceptId).matches()) {
      throw new InvalidTerminologyConceptIdException();
    }
    TerminologyCatalog catalog = catalogService.current();
    Concept concept = catalog.concepts().get(conceptId);
    if (concept == null) {
      throw new TerminologyConceptNotFoundException();
    }
    if (concept.status() == ConceptStatus.RETIRED) {
      throw new TerminologyConceptRetiredException(concept.replacedBy());
    }
    return toDetail(concept, catalog.forbiddenTerms());
  }

  private void count(String metric, String conceptId, TermContext context) {
    // Etiquetas acotadas: ~15 conceptos × 2 idiomas.
    Counter.builder(metric)
        .tag("concept", conceptId)
        .tag("locale", context.locale().wire())
        .register(meterRegistry)
        .increment();
  }

  private static TerminologyBundleResponse.Term toTerm(ResolvedTerm resolved) {
    ConceptVariant variant = resolved.variant();
    return new TerminologyBundleResponse.Term(
        variant.label(),
        variant.shortLabel(),
        variant.definition(),
        resolved.concept().conceptVersion(),
        resolved.concept().status().wire(),
        resolved.concept().replacedBy(),
        new TerminologyBundleResponse.ResolvedFrom(
            variant.locale().wire(),
            variant.region(),
            variant.assetClass() == null ? null : variant.assetClass().wire(),
            variant.level() == null ? null : variant.level().wire()));
  }

  private static TerminologyBundleResponse.Context toContext(TermContext context) {
    return new TerminologyBundleResponse.Context(
        context.locale().wire(),
        context.region(),
        context.domain().wire(),
        context.assetClass() == null ? null : context.assetClass().wire(),
        context.level().wire());
  }

  private static ConceptDetailResponse toDetail(Concept concept, List<ForbiddenTerm> forbidden) {
    List<ConceptDetailResponse.Variant> variants =
        concept.variants().stream()
            .sorted(
                java.util.Comparator.comparing((ConceptVariant v) -> v.locale().wire())
                    .thenComparingInt(ConceptVariant::specificity))
            .map(
                v ->
                    new ConceptDetailResponse.Variant(
                        v.locale().wire(),
                        v.region(),
                        v.assetClass() == null ? null : v.assetClass().wire(),
                        v.domain() == null ? null : v.domain().wire(),
                        v.level() == null ? null : v.level().wire(),
                        v.label(),
                        v.shortLabel(),
                        v.definition()))
            .toList();
    List<ConceptDetailResponse.Forbidden> applicable =
        forbidden.stream()
            .filter(f -> f.conceptId() == null || f.conceptId().equals(concept.id()))
            .map(
                f ->
                    new ConceptDetailResponse.Forbidden(
                        f.locale().wire(),
                        f.region(),
                        f.term(),
                        f.scope() == ForbiddenScope.LABEL_ONLY ? "labelOnly" : "allText"))
            .toList();
    return new ConceptDetailResponse(
        concept.id(),
        concept.status().wire(),
        concept.conceptVersion(),
        concept.replacedBy(),
        new ConceptDetailResponse.Computation(
            concept.computation().method(),
            concept.computation().sourceFields(),
            concept.computation().inflationAdjusted()),
        concept.notEquivalentTo(),
        variants,
        applicable);
  }
}
