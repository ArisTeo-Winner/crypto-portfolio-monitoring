package com.mx.cryptomonitor.unit.terminology.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import com.mx.cryptomonitor.terminology.application.service.TerminologyCatalogService;
import com.mx.cryptomonitor.terminology.domain.model.Concept;
import com.mx.cryptomonitor.terminology.domain.model.ConceptEntity;
import com.mx.cryptomonitor.terminology.domain.model.ConceptNotEquivalentEntity;
import com.mx.cryptomonitor.terminology.domain.model.ConceptStatus;
import com.mx.cryptomonitor.terminology.domain.model.ConceptVariantEntity;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenScope;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenTermEntity;
import com.mx.cryptomonitor.terminology.domain.model.SemanticVersion;
import com.mx.cryptomonitor.terminology.domain.model.TermAssetClass;
import com.mx.cryptomonitor.terminology.domain.model.TerminologyCatalog;
import com.mx.cryptomonitor.terminology.domain.model.TerminologyReleaseEntity;
import com.mx.cryptomonitor.terminology.domain.repository.ConceptNotEquivalentRepository;
import com.mx.cryptomonitor.terminology.domain.repository.ConceptRepository;
import com.mx.cryptomonitor.terminology.domain.repository.ConceptVariantRepository;
import com.mx.cryptomonitor.terminology.domain.repository.ForbiddenTermRepository;
import com.mx.cryptomonitor.terminology.domain.repository.TerminologyReleaseRepository;

class TerminologyCatalogServiceTest {

  private final ConceptRepository concepts = mock(ConceptRepository.class);
  private final ConceptVariantRepository variants = mock(ConceptVariantRepository.class);
  private final ConceptNotEquivalentRepository notEquivalents =
      mock(ConceptNotEquivalentRepository.class);
  private final ForbiddenTermRepository forbidden = mock(ForbiddenTermRepository.class);
  private final TerminologyReleaseRepository releases = mock(TerminologyReleaseRepository.class);

  private TerminologyCatalogService service;

  // Los mocks de entidades se crean antes de cada when(): crearlos dentro de thenReturn deja un
  // stubbing a medias y Mockito lanza UnfinishedStubbingException.
  @BeforeEach
  void setUp() {
    service =
        new TerminologyCatalogService(concepts, variants, notEquivalents, forbidden, releases);
    List<ConceptEntity> conceptRows = List.of(concept("fin.shares", "APPROVED"));
    List<ConceptVariantEntity> variantRows =
        List.of(
            variant("fin.shares", "es", null, "Títulos"),
            variant("fin.shares", "es", "crypto", "Unidades"),
            variant("fin.shares", "en", null, "Shares"));
    List<ConceptNotEquivalentEntity> notEquivalentRows =
        List.of(notEquivalent("fin.shares", "fin.portfolio"));
    List<ForbiddenTermEntity> forbiddenRows = List.of(forbiddenTerm("es", "cartera", "ALL_TEXT"));
    List<TerminologyReleaseEntity> releaseRows =
        List.of(release("1.0.0"), release("1.10.0"), release("1.2.0"));

    when(concepts.findAll()).thenReturn(conceptRows);
    when(variants.findAll()).thenReturn(variantRows);
    when(notEquivalents.findAll()).thenReturn(notEquivalentRows);
    when(forbidden.findAll()).thenReturn(forbiddenRows);
    when(releases.findAll()).thenReturn(releaseRows);
  }

  @Test
  @DisplayName("Carga el catálogo: versión semver máxima, variantes y valores del contrato")
  void loadsCatalog() {
    TerminologyCatalog catalog = service.current();

    assertThat(catalog.version()).isEqualTo(new SemanticVersion(1, 10, 0));
    Concept shares = catalog.concepts().get("fin.shares");
    assertThat(shares.status()).isEqualTo(ConceptStatus.APPROVED);
    assertThat(shares.notEquivalentTo()).containsExactly("fin.portfolio");
    assertThat(shares.variants())
        .anySatisfy(v -> assertThat(v.assetClass()).isEqualTo(TermAssetClass.CRYPTO))
        .hasSize(3);
    assertThat(catalog.forbiddenTerms())
        .singleElement()
        .satisfies(f -> assertThat(f.scope()).isEqualTo(ForbiddenScope.ALL_TEXT));
  }

  @Test
  @DisplayName("Sin releases la versión es 0.0.0")
  void noReleaseMeansZeroVersion() {
    when(releases.findAll()).thenReturn(List.of());

    assertThat(service.current().version()).isEqualTo(SemanticVersion.NONE);
  }

  @Test
  @DisplayName("Si la recarga falla, se conserva la instantánea anterior")
  void failedRefreshKeepsPreviousSnapshot() {
    TerminologyCatalog first = service.current();
    when(concepts.findAll()).thenThrow(new DataAccessResourceFailureException("down"));

    service.refresh();

    assertThat(service.current()).isSameAs(first);
  }

  @Test
  @DisplayName("La recarga publica la versión nueva")
  void refreshPicksUpNewRelease() {
    service.current();
    List<TerminologyReleaseEntity> newRelease = List.of(release("2.0.0"));
    when(releases.findAll()).thenReturn(newRelease);

    service.refresh();

    assertThat(service.current().version()).isEqualTo(new SemanticVersion(2, 0, 0));
  }

  private static ConceptEntity concept(String id, String status) {
    ConceptEntity entity = mock(ConceptEntity.class);
    when(entity.getId()).thenReturn(id);
    when(entity.getStatus()).thenReturn(status);
    when(entity.getConceptVersion()).thenReturn("1.0.0");
    return entity;
  }

  private static ConceptVariantEntity variant(
      String conceptId, String locale, String assetClass, String label) {
    ConceptVariantEntity entity = mock(ConceptVariantEntity.class);
    when(entity.getId()).thenReturn(UUID.randomUUID());
    when(entity.getConceptId()).thenReturn(conceptId);
    when(entity.getLocale()).thenReturn(locale);
    when(entity.getAssetClass()).thenReturn(assetClass);
    when(entity.getLabel()).thenReturn(label);
    when(entity.getDefinition()).thenReturn("Definición de " + label);
    return entity;
  }

  private static ConceptNotEquivalentEntity notEquivalent(String conceptId, String other) {
    ConceptNotEquivalentEntity entity = mock(ConceptNotEquivalentEntity.class);
    when(entity.getConceptId()).thenReturn(conceptId);
    when(entity.getOtherConceptId()).thenReturn(other);
    return entity;
  }

  private static ForbiddenTermEntity forbiddenTerm(String locale, String term, String scope) {
    ForbiddenTermEntity entity = mock(ForbiddenTermEntity.class);
    when(entity.getLocale()).thenReturn(locale);
    when(entity.getTerm()).thenReturn(term);
    when(entity.getScope()).thenReturn(scope);
    return entity;
  }

  private static TerminologyReleaseEntity release(String version) {
    TerminologyReleaseEntity entity = mock(TerminologyReleaseEntity.class);
    when(entity.getVersion()).thenReturn(version);
    return entity;
  }
}
