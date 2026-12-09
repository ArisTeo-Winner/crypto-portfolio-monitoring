package com.mx.cryptomonitor.unit.terminology.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.terminology.application.dto.response.ConceptDetailResponse;
import com.mx.cryptomonitor.terminology.application.dto.response.TerminologyBundleResponse;
import com.mx.cryptomonitor.terminology.application.service.TerminologyCatalogService;
import com.mx.cryptomonitor.terminology.application.service.TerminologyQueryService;
import com.mx.cryptomonitor.terminology.domain.exception.InvalidTerminologyConceptIdException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptNotFoundException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptRetiredException;
import com.mx.cryptomonitor.terminology.domain.model.Concept;
import com.mx.cryptomonitor.terminology.domain.model.ConceptComputation;
import com.mx.cryptomonitor.terminology.domain.model.ConceptStatus;
import com.mx.cryptomonitor.terminology.domain.model.ConceptVariant;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenScope;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenTerm;
import com.mx.cryptomonitor.terminology.domain.model.InvestorLevel;
import com.mx.cryptomonitor.terminology.domain.model.SemanticVersion;
import com.mx.cryptomonitor.terminology.domain.model.TermContext;
import com.mx.cryptomonitor.terminology.domain.model.TermDomain;
import com.mx.cryptomonitor.terminology.domain.model.TermLocale;
import com.mx.cryptomonitor.terminology.domain.model.TerminologyCatalog;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class TerminologyQueryServiceTest {

  private static final TermContext ES_MX =
      new TermContext(TermLocale.ES, "MX", TermDomain.PORTFOLIO, null, InvestorLevel.DEFAULT);

  private final TerminologyCatalogService catalogService = mock(TerminologyCatalogService.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private TerminologyQueryService service;

  @BeforeEach
  void setUp() {
    service = new TerminologyQueryService(catalogService, meters);
    when(catalogService.current())
        .thenReturn(
            TerminologyCatalog.of(
                new SemanticVersion(1, 1, 0),
                Map.of(
                    "fin.pnl.unrealized",
                        concept(
                            "fin.pnl.unrealized",
                            ConceptStatus.APPROVED,
                            null,
                            base(TermLocale.ES, "Ganancia no realizada"),
                            base(TermLocale.EN, "Unrealized gain")),
                    "fin.invested.cumulative",
                        concept(
                            "fin.invested.cumulative",
                            ConceptStatus.DEPRECATED,
                            "fin.pnl.unrealized",
                            base(TermLocale.ES, "Total invertido"),
                            base(TermLocale.EN, "Total invested")),
                    "fin.shares",
                        concept(
                            "fin.shares",
                            ConceptStatus.DRAFT,
                            null,
                            base(TermLocale.ES, "Títulos"),
                            base(TermLocale.EN, "Shares")),
                    "fin.portfolio",
                        concept(
                            "fin.portfolio",
                            ConceptStatus.APPROVED,
                            null,
                            base(TermLocale.EN, "Portfolio")),
                    "fin.cryptoWallet",
                        concept(
                            "fin.cryptoWallet",
                            ConceptStatus.RETIRED,
                            "fin.portfolio",
                            base(TermLocale.ES, "Monedero"),
                            base(TermLocale.EN, "Wallet"))),
                List.of(
                    new ForbiddenTerm(
                        TermLocale.ES, null, null, "cartera", ForbiddenScope.ALL_TEXT))));
  }

  @Test
  @DisplayName("El paquete trae solo conceptos servibles, ordenados por ID, con la versión vigente")
  void bundleServesApprovedAndDeprecatedOnly() {
    TerminologyBundleResponse bundle = service.bundle(ES_MX);

    assertThat(bundle.version()).isEqualTo("1.1.0");
    assertThat(bundle.terms().keySet())
        .containsExactly("fin.invested.cumulative", "fin.pnl.unrealized", "fin.portfolio");
    assertThat(bundle.context())
        .isEqualTo(new TerminologyBundleResponse.Context("es", "MX", "portfolio", null, "default"));
    TerminologyBundleResponse.Term term = bundle.terms().get("fin.pnl.unrealized");
    assertThat(term.label()).isEqualTo("Ganancia no realizada");
    assertThat(term.conceptVersion()).isEqualTo("1.0.0");
    assertThat(term.resolvedFrom())
        .isEqualTo(new TerminologyBundleResponse.ResolvedFrom("es", null, null, null));
  }

  @Test
  @DisplayName("Cada término lleva su estado y a qué concepto migrar si es obsoleto")
  void termCarriesStatusAndReplacement() {
    TerminologyBundleResponse bundle = service.bundle(ES_MX);

    TerminologyBundleResponse.Term approved = bundle.terms().get("fin.pnl.unrealized");
    assertThat(approved.status()).isEqualTo("approved");
    assertThat(approved.replacedBy()).isNull();
    TerminologyBundleResponse.Term deprecated = bundle.terms().get("fin.invested.cumulative");
    assertThat(deprecated.status()).isEqualTo("deprecated");
    assertThat(deprecated.replacedBy()).isEqualTo("fin.pnl.unrealized");
  }

  @Test
  @DisplayName("Un término sin español sale en inglés y cuenta como faltante")
  void fallbackIsReportedAndCounted() {
    TerminologyBundleResponse bundle = service.bundle(ES_MX);

    assertThat(bundle.terms().get("fin.portfolio").resolvedFrom().locale()).isEqualTo("en");
    assertThat(
            meters
                .get("terminology.term.fallback")
                .tag("concept", "fin.portfolio")
                .tag("locale", "es")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  @DisplayName("El detalle incluye borradores con su estado")
  void conceptDetailIncludesDrafts() {
    ConceptDetailResponse detail = service.concept("fin.shares");

    assertThat(detail.status()).isEqualTo("draft");
    assertThat(detail.variants())
        .extracting(ConceptDetailResponse.Variant::label)
        .containsExactly("Shares", "Títulos");
    assertThat(detail.forbiddenTerms())
        .containsExactly(new ConceptDetailResponse.Forbidden("es", null, "cartera", "allText"));
  }

  @Test
  void unknownConceptIsNotFound() {
    assertThatThrownBy(() -> service.concept("fin.nope"))
        .isInstanceOf(TerminologyConceptNotFoundException.class);
  }

  @Test
  @DisplayName("Un ID fuera de la convención es 400 y no consulta el catálogo")
  void malformedConceptIdIsRejectedBeforeTheCatalog() {
    for (String id :
        new String[] {
          "../../etc", "FIN.pnl", "fin", "fin.", "fin.Pnl", "fin.pnl.<script>", "fin.pnl/x", ""
        }) {
      assertThatThrownBy(() -> service.concept(id))
          .as(id)
          .isInstanceOf(InvalidTerminologyConceptIdException.class);
    }
    assertThatThrownBy(() -> service.concept(null))
        .isInstanceOf(InvalidTerminologyConceptIdException.class);
    assertThatThrownBy(() -> service.concept("fin." + "a".repeat(97)))
        .isInstanceOf(InvalidTerminologyConceptIdException.class);
    verifyNoInteractions(catalogService);
  }

  @Test
  @DisplayName("Un concepto retirado es 410 con su reemplazo")
  void retiredConceptIsGone() {
    assertThatThrownBy(() -> service.concept("fin.cryptoWallet"))
        .isInstanceOfSatisfying(
            TerminologyConceptRetiredException.class,
            ex -> assertThat(ex.getReplacedBy()).isEqualTo("fin.portfolio"));
  }

  private static Concept concept(
      String id, ConceptStatus status, String replacedBy, ConceptVariant... variants) {
    return new Concept(
        id,
        status,
        "1.0.0",
        replacedBy,
        new ConceptComputation(null, null, null),
        List.of(),
        List.of(variants));
  }

  private static ConceptVariant base(TermLocale locale, String label) {
    return new ConceptVariant(
        locale, null, null, null, null, label, null, "Definición de " + label);
  }
}
