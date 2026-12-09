package com.mx.cryptomonitor.unit.terminology.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.terminology.application.service.TerminologyContextParser;
import com.mx.cryptomonitor.terminology.domain.exception.InvalidTerminologyContextException;
import com.mx.cryptomonitor.terminology.domain.model.InvestorLevel;
import com.mx.cryptomonitor.terminology.domain.model.TermAssetClass;
import com.mx.cryptomonitor.terminology.domain.model.TermContext;
import com.mx.cryptomonitor.terminology.domain.model.TermDomain;
import com.mx.cryptomonitor.terminology.domain.model.TermLocale;

class TerminologyContextParserTest {

  private final TerminologyContextParser parser = new TerminologyContextParser();

  @Test
  void parsesAFullContext() {
    TermContext context =
        parser.parse(
            params(
                "locale",
                "es",
                "region",
                "MX",
                "domain",
                "portfolio",
                "assetClass",
                "fixedIncome",
                "level",
                "default"));

    assertThat(context)
        .isEqualTo(
            new TermContext(
                TermLocale.ES,
                "MX",
                TermDomain.PORTFOLIO,
                TermAssetClass.FIXED_INCOME,
                InvestorLevel.DEFAULT));
  }

  @Test
  @DisplayName("Opcionales ausentes o vacíos: sin región, sin activo, nivel default")
  void optionalsDefault() {
    TermContext context =
        parser.parse(params("locale", "en", "domain", "transactions", "region", ""));

    assertThat(context.region()).isNull();
    assertThat(context.assetClass()).isNull();
    assertThat(context.level()).isEqualTo(InvestorLevel.DEFAULT);
  }

  @Test
  void rejectsMissingRequiredParameters() {
    assertThatThrownBy(() -> parser.parse(params()))
        .isInstanceOfSatisfying(
            InvalidTerminologyContextException.class, ex -> assertThat(ex.getErrors()).hasSize(2));
  }

  @Test
  @DisplayName("Un parámetro desconocido es 400, no se ignora")
  void rejectsUnknownParameter() {
    assertThatThrownBy(
            () -> parser.parse(params("locale", "es", "domain", "portfolio", "lang", "es")))
        .isInstanceOfSatisfying(
            InvalidTerminologyContextException.class,
            ex -> assertThat(ex.getErrors()).containsExactly("Parámetro no permitido: lang"));
  }

  @Test
  @DisplayName("No refleja nombres de parámetro arbitrarios en el error")
  void doesNotEchoUnsafeParameterNames() {
    assertThatThrownBy(
            () ->
                parser.parse(
                    params(
                        "locale", "es", "domain", "portfolio", "<script>alert(1)</script>", "x")))
        .isInstanceOfSatisfying(
            InvalidTerminologyContextException.class,
            ex ->
                assertThat(ex.getErrors())
                    .containsExactly("Parámetro no permitido: (nombre inválido)"));
  }

  @Test
  void rejectsRepeatedParameter() {
    Map<String, String[]> params = params("domain", "portfolio");
    params.put("locale", new String[] {"es", "en"});

    assertThatThrownBy(() -> parser.parse(params))
        .isInstanceOfSatisfying(
            InvalidTerminologyContextException.class,
            ex -> assertThat(ex.getErrors()).contains("Parámetro repetido: locale"));
  }

  @Test
  @DisplayName("es-MX en un solo campo, región en minúsculas o inexistente: inválidos")
  void rejectsInvalidValues() {
    assertThatThrownBy(() -> parser.parse(params("locale", "es-MX", "domain", "portfolio")))
        .isInstanceOf(InvalidTerminologyContextException.class);
    assertThatThrownBy(
            () -> parser.parse(params("locale", "es", "domain", "portfolio", "region", "mx")))
        .isInstanceOf(InvalidTerminologyContextException.class);
    assertThatThrownBy(
            () -> parser.parse(params("locale", "es", "domain", "portfolio", "region", "ZZ")))
        .isInstanceOf(InvalidTerminologyContextException.class);
    assertThatThrownBy(() -> parser.parse(params("locale", "es", "domain", "investing")))
        .isInstanceOf(InvalidTerminologyContextException.class);
  }

  @Test
  @DisplayName("En v1 level solo admite default")
  void rejectsNonDefaultLevel() {
    assertThatThrownBy(
            () -> parser.parse(params("locale", "es", "domain", "portfolio", "level", "beginner")))
        .isInstanceOfSatisfying(
            InvalidTerminologyContextException.class,
            ex -> assertThat(ex.getErrors()).containsExactly("level solo admite default en v1"));
  }

  private static Map<String, String[]> params(String... pairs) {
    Map<String, String[]> map = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      map.put(pairs[i], new String[] {pairs[i + 1]});
    }
    return map;
  }
}
