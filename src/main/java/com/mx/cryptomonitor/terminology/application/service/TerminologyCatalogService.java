package com.mx.cryptomonitor.terminology.application.service;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.terminology.domain.model.Concept;
import com.mx.cryptomonitor.terminology.domain.model.ConceptComputation;
import com.mx.cryptomonitor.terminology.domain.model.ConceptEntity;
import com.mx.cryptomonitor.terminology.domain.model.ConceptNotEquivalentEntity;
import com.mx.cryptomonitor.terminology.domain.model.ConceptStatus;
import com.mx.cryptomonitor.terminology.domain.model.ConceptVariant;
import com.mx.cryptomonitor.terminology.domain.model.ConceptVariantEntity;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenScope;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenTerm;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenTermEntity;
import com.mx.cryptomonitor.terminology.domain.model.InvestorLevel;
import com.mx.cryptomonitor.terminology.domain.model.SemanticVersion;
import com.mx.cryptomonitor.terminology.domain.model.TermAssetClass;
import com.mx.cryptomonitor.terminology.domain.model.TermDomain;
import com.mx.cryptomonitor.terminology.domain.model.TermLocale;
import com.mx.cryptomonitor.terminology.domain.model.TerminologyCatalog;
import com.mx.cryptomonitor.terminology.domain.model.TerminologyReleaseEntity;
import com.mx.cryptomonitor.terminology.domain.repository.ConceptNotEquivalentRepository;
import com.mx.cryptomonitor.terminology.domain.repository.ConceptRepository;
import com.mx.cryptomonitor.terminology.domain.repository.ConceptVariantRepository;
import com.mx.cryptomonitor.terminology.domain.repository.ForbiddenTermRepository;
import com.mx.cryptomonitor.terminology.domain.repository.TerminologyReleaseRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Catálogo completo en memoria del proceso (ADR-0049 D5). Son ~15 conceptos y menos de 100 filas:
 * se recarga entero cada {@code terminology.catalog.refresh-ms} (60 s), lo que cumple "una versión
 * nueva cambia el ETag en todas las instancias en ≤ 60 s" (FDR-02) sin ir a la base por petición.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TerminologyCatalogService {

  private final ConceptRepository concepts;
  private final ConceptVariantRepository variants;
  private final ConceptNotEquivalentRepository notEquivalents;
  private final ForbiddenTermRepository forbiddenTerms;
  private final TerminologyReleaseRepository releases;

  private volatile TerminologyCatalog snapshot;

  /**
   * Si la primera carga falla, la excepción sube y la petición responde 5xx: el BFF sigue con su
   * última versión. Nunca se sirve un paquete parcial (FDR-06).
   */
  public TerminologyCatalog current() {
    TerminologyCatalog current = snapshot;
    if (current != null) {
      return current;
    }
    synchronized (this) {
      if (snapshot == null) {
        snapshot = load();
      }
      return snapshot;
    }
  }

  @Scheduled(
      fixedDelayString = "${terminology.catalog.refresh-ms:60000}",
      initialDelayString = "${terminology.catalog.refresh-ms:60000}")
  public void refresh() {
    try {
      TerminologyCatalog fresh = load();
      TerminologyCatalog previous = snapshot;
      snapshot = fresh;
      if (previous != null && !previous.version().equals(fresh.version())) {
        log.info("Terminología: versión {} reemplaza a {}", fresh.version(), previous.version());
      }
    } catch (DataAccessException ex) {
      // Una caída momentánea de la base no debe vaciar el catálogo que ya se está sirviendo.
      log.warn(
          "Terminología: no se pudo recargar el catálogo; se conserva la versión anterior ({})",
          ex.getClass().getSimpleName());
    }
  }

  TerminologyCatalog load() {
    Map<String, List<ConceptVariant>> variantsByConcept =
        variants.findAll().stream()
            .collect(
                Collectors.groupingBy(
                    ConceptVariantEntity::getConceptId,
                    Collectors.mapping(TerminologyCatalogService::toVariant, Collectors.toList())));
    Map<String, List<String>> notEquivalentByConcept =
        notEquivalents.findAll().stream()
            .collect(
                Collectors.groupingBy(
                    ConceptNotEquivalentEntity::getConceptId,
                    Collectors.mapping(
                        ConceptNotEquivalentEntity::getOtherConceptId,
                        Collectors.collectingAndThen(
                            Collectors.toList(), list -> list.stream().sorted().toList()))));

    Map<String, Concept> byId = new HashMap<>();
    for (ConceptEntity entity : concepts.findAll()) {
      Concept concept =
          new Concept(
              entity.getId(),
              ConceptStatus.valueOf(entity.getStatus()),
              entity.getConceptVersion(),
              entity.getReplacedBy(),
              new ConceptComputation(
                  entity.getComputationMethod(),
                  splitFields(entity.getSourceFields()),
                  entity.getInflationAdjusted()),
              notEquivalentByConcept.getOrDefault(entity.getId(), List.of()),
              variantsByConcept.getOrDefault(entity.getId(), List.of()));
      warnIfIncomplete(concept);
      byId.put(concept.id(), concept);
    }

    List<ForbiddenTerm> forbidden =
        forbiddenTerms.findAll().stream().map(TerminologyCatalogService::toForbidden).toList();

    SemanticVersion version =
        releases.findAll().stream()
            .map(TerminologyReleaseEntity::getVersion)
            .map(SemanticVersion::parse)
            .max(SemanticVersion::compareTo)
            .orElse(SemanticVersion.NONE);

    return TerminologyCatalog.of(version, byId, forbidden);
  }

  /** R1: un concepto servible necesita una variante base por cada idioma soportado. */
  private static void warnIfIncomplete(Concept concept) {
    if (!concept.status().servable()) {
      return;
    }
    for (TermLocale locale : TermLocale.values()) {
      boolean hasBase =
          concept.variants().stream().anyMatch(v -> v.locale() == locale && v.isBase());
      if (!hasBase) {
        log.error(
            "Terminología: el concepto {} no tiene variante base en '{}'",
            concept.id(),
            locale.wire());
      }
    }
  }

  private static ConceptVariant toVariant(ConceptVariantEntity entity) {
    return new ConceptVariant(
        wire(entity.getLocale(), TermLocale::fromWire, "locale"),
        entity.getRegion(),
        entity.getAssetClass() == null
            ? null
            : wire(entity.getAssetClass(), TermAssetClass::fromWire, "asset_class"),
        entity.getDomain() == null
            ? null
            : wire(entity.getDomain(), TermDomain::fromWire, "domain"),
        entity.getInvestorLevel() == null
            ? null
            : wire(entity.getInvestorLevel(), InvestorLevel::fromWire, "investor_level"),
        entity.getLabel(),
        entity.getShortLabel(),
        entity.getDefinition());
  }

  private static ForbiddenTerm toForbidden(ForbiddenTermEntity entity) {
    return new ForbiddenTerm(
        wire(entity.getLocale(), TermLocale::fromWire, "locale"),
        entity.getRegion(),
        entity.getConceptId(),
        entity.getTerm(),
        ForbiddenScope.valueOf(entity.getScope()));
  }

  // Los CHECK de la migración impiden valores fuera del contrato; si aparece uno, es un error de
  // datos.
  private static <T> T wire(
      String value, Function<String, java.util.Optional<T>> parser, String column) {
    return parser
        .apply(value)
        .orElseThrow(
            () -> new IllegalStateException("Valor no soportado en terminology." + column));
  }

  private static List<String> splitFields(String value) {
    if (value == null || value.isBlank()) {
      return List.of();
    }
    return Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
  }
}
