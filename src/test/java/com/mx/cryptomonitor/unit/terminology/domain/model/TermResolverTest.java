package com.mx.cryptomonitor.unit.terminology.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.terminology.domain.model.Concept;
import com.mx.cryptomonitor.terminology.domain.model.ConceptComputation;
import com.mx.cryptomonitor.terminology.domain.model.ConceptStatus;
import com.mx.cryptomonitor.terminology.domain.model.ConceptVariant;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenScope;
import com.mx.cryptomonitor.terminology.domain.model.ForbiddenTerm;
import com.mx.cryptomonitor.terminology.domain.model.InvestorLevel;
import com.mx.cryptomonitor.terminology.domain.model.ResolvedTerm;
import com.mx.cryptomonitor.terminology.domain.model.TermAssetClass;
import com.mx.cryptomonitor.terminology.domain.model.TermContext;
import com.mx.cryptomonitor.terminology.domain.model.TermDomain;
import com.mx.cryptomonitor.terminology.domain.model.TermLocale;
import com.mx.cryptomonitor.terminology.domain.model.TermResolver;

class TermResolverTest {

  private static final ConceptComputation NO_COMPUTATION = new ConceptComputation(null, null, null);

  @Test
  @DisplayName("Sin variante exacta usa la base del idioma e informa de dónde salió")
  void usesBaseVariantWhenNoExactMatch() {
    Concept shares =
        concept(
            "fin.shares",
            variant(TermLocale.ES, null, null, "Títulos", "Unidades de una acción o ETF."),
            variant(TermLocale.ES, null, TermAssetClass.CRYPTO, "Unidades", "Cantidad de cripto."));

    ResolvedTerm resolved =
        TermResolver.resolve(shares, context(TermLocale.ES, "MX", TermAssetClass.EQUITY), List.of())
            .orElseThrow();

    assertThat(resolved.variant().label()).isEqualTo("Títulos");
    assertThat(resolved.variant().assetClass()).isNull();
    assertThat(resolved.fellBackToDefaultLocale()).isFalse();
  }

  @Test
  @DisplayName("La variante por tipo de activo gana a la base")
  void assetClassVariantWins() {
    Concept shares =
        concept(
            "fin.shares",
            variant(TermLocale.ES, null, null, "Títulos", "Unidades de una acción o ETF."),
            variant(TermLocale.ES, null, TermAssetClass.CRYPTO, "Unidades", "Cantidad de cripto."));

    ResolvedTerm resolved =
        TermResolver.resolve(shares, context(TermLocale.ES, null, TermAssetClass.CRYPTO), List.of())
            .orElseThrow();

    assertThat(resolved.variant().label()).isEqualTo("Unidades");
  }

  @Test
  @DisplayName("La variante por región solo aplica en esa región")
  void regionVariantOnlyAppliesToItsRegion() {
    Concept bonds =
        concept(
            "fin.fixedIncome.government",
            variant(TermLocale.ES, "MX", null, "CETES", "Deuda del gobierno de México."),
            variant(TermLocale.ES, null, null, "Bonos gubernamentales", "Deuda de un gobierno."));

    assertThat(label(bonds, context(TermLocale.ES, "MX", null))).isEqualTo("CETES");
    assertThat(label(bonds, context(TermLocale.ES, "ES", null))).isEqualTo("Bonos gubernamentales");
    assertThat(label(bonds, context(TermLocale.ES, null, null))).isEqualTo("Bonos gubernamentales");
  }

  @Test
  @DisplayName("assetClass pesa más que la región (orden de especificidad del PRD)")
  void assetClassOutranksRegion() {
    Concept concept =
        concept(
            "fin.shares",
            variant(TermLocale.ES, "MX", null, "Por región", "Def."),
            variant(TermLocale.ES, null, TermAssetClass.CRYPTO, "Por activo", "Def."));

    assertThat(label(concept, context(TermLocale.ES, "MX", TermAssetClass.CRYPTO)))
        .isEqualTo("Por activo");
  }

  @Test
  @DisplayName("Sin variante en el idioma pedido cae a inglés y lo marca como faltante")
  void fallsBackToEnglish() {
    Concept concept =
        concept("fin.portfolio", variant(TermLocale.EN, null, null, "Portfolio", "All."));

    ResolvedTerm resolved =
        TermResolver.resolve(concept, context(TermLocale.ES, "MX", null), List.of()).orElseThrow();

    assertThat(resolved.variant().locale()).isEqualTo(TermLocale.EN);
    assertThat(resolved.fellBackToDefaultLocale()).isTrue();
  }

  @Test
  @DisplayName("Sin ninguna variante utilizable no inventa texto")
  void nothingUsableReturnsEmpty() {
    Concept concept =
        concept("fin.portfolio", variant(TermLocale.ES, "MX", null, "Portafolio", "Def."));

    assertThat(TermResolver.resolve(concept, context(TermLocale.EN, "US", null), List.of()))
        .isEmpty();
  }

  @Test
  @DisplayName(
      "Una variante con término prohibido se descarta, sin distinguir acentos ni mayúsculas")
  void forbiddenVariantIsSkipped() {
    Concept concept =
        concept(
            "fin.invested.cumulative",
            variant(TermLocale.ES, "MX", null, "Costo Básico", "Def."),
            variant(TermLocale.ES, null, null, "Total invertido", "Def."));
    ForbiddenTerm forbidden =
        new ForbiddenTerm(
            TermLocale.ES,
            "MX",
            "fin.invested.cumulative",
            "costo basico",
            ForbiddenScope.ALL_TEXT);

    assertThat(label(concept, context(TermLocale.ES, "MX", null), forbidden))
        .isEqualTo("Total invertido");
  }

  @Test
  @DisplayName("El prohibido de una región no afecta a otra")
  void forbiddenOnlyInItsRegion() {
    Concept concept =
        concept("fin.costBasis.open", variant(TermLocale.ES, null, null, "Costo base", "Def."));
    ForbiddenTerm forbidden =
        new ForbiddenTerm(
            TermLocale.ES, "MX", "fin.costBasis.open", "costo base", ForbiddenScope.ALL_TEXT);

    assertThat(
            TermResolver.resolve(concept, context(TermLocale.ES, "AR", null), List.of(forbidden)))
        .isPresent();
    // En MX la única variante en español queda prohibida y no hay inglés: no se sirve.
    assertThat(
            TermResolver.resolve(concept, context(TermLocale.ES, "MX", null), List.of(forbidden)))
        .isEmpty();
  }

  @Test
  @DisplayName("LABEL_ONLY permite el término dentro de la definición")
  void labelOnlyIgnoresDefinition() {
    Concept concept =
        concept(
            "fin.costBasis.open",
            variant(
                TermLocale.ES,
                null,
                null,
                "Costo de posiciones abiertas",
                "Calculado con costo promedio ponderado."));
    ForbiddenTerm forbidden =
        new ForbiddenTerm(
            TermLocale.ES, null, "fin.costBasis.open", "costo promedio", ForbiddenScope.LABEL_ONLY);

    assertThat(label(concept, context(TermLocale.ES, "MX", null), forbidden))
        .isEqualTo("Costo de posiciones abiertas");
  }

  @Test
  @DisplayName("El prohibido busca la palabra completa: 'wallet' no prohíbe 'wallets2go'")
  void forbiddenMatchesWholeWords() {
    ForbiddenTerm forbidden =
        new ForbiddenTerm(TermLocale.ES, null, null, "wallet", ForbiddenScope.ALL_TEXT);

    assertThat(forbidden.foundIn(variant(TermLocale.ES, null, null, "Wallets2go", "Def.")))
        .isFalse();
    assertThat(forbidden.foundIn(variant(TermLocale.ES, null, null, "Tu Wallet", "Def."))).isTrue();
  }

  private static String label(Concept concept, TermContext context, ForbiddenTerm... forbidden) {
    return TermResolver.resolve(concept, context, List.of(forbidden))
        .orElseThrow()
        .variant()
        .label();
  }

  private static TermContext context(TermLocale locale, String region, TermAssetClass assetClass) {
    return new TermContext(locale, region, TermDomain.PORTFOLIO, assetClass, InvestorLevel.DEFAULT);
  }

  private static Concept concept(String id, ConceptVariant... variants) {
    return new Concept(
        id, ConceptStatus.APPROVED, "1.0.0", null, NO_COMPUTATION, List.of(), List.of(variants));
  }

  private static ConceptVariant variant(
      TermLocale locale,
      String region,
      TermAssetClass assetClass,
      String label,
      String definition) {
    return new ConceptVariant(locale, region, assetClass, null, null, label, label, definition);
  }
}
