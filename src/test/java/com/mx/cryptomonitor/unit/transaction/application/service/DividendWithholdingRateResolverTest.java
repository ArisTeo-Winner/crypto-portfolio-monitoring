package com.mx.cryptomonitor.unit.transaction.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.transaction.application.service.DividendWithholdingRateResolver;
import com.mx.cryptomonitor.transaction.application.service.DividendWithholdingRateResolver.ResolvedWithholding;
import com.mx.cryptomonitor.transaction.domain.dividend.DividendTaxBreakdown;
import com.mx.cryptomonitor.transaction.domain.dividend.DividendTaxCalculator;

/** ADR-0047 D6: la retención de un dividendo sale de las reglas vigentes en su fecha de pago. */
@ExtendWith(MockitoExtension.class)
class DividendWithholdingRateResolverTest {

  private static final UUID MX_RULES = UUID.fromString("a0470000-0000-4000-8000-000000000001");
  private static final UUID US_RULES = UUID.fromString("a0470000-0000-4000-8000-000000000002");
  private static final LocalDate PAY = LocalDate.of(2026, 12, 15);

  @Mock private RateQueryPort rates;

  private final DividendTaxCalculator calculator = new DividendTaxCalculator();

  @Test
  void aUsDividendUsesTheTreatyRateAndMexicoWithholdsOnTheNet() {
    when(rates.taxRule("US", "DIVIDEND_WITHHOLDING_SOURCE", "GENERAL", "US", "TREATY_W8BEN", PAY))
        .thenReturn(
            Optional.of(
                rule(
                    US_RULES,
                    "DIVIDEND_WITHHOLDING_SOURCE",
                    "US",
                    "TREATY_W8BEN",
                    "0.10",
                    "ON_GROSS_DIVIDEND")));
    when(rates.taxRule("MX", "DIVIDEND_WITHHOLDING_MX", "GENERAL", "US", "ANY", PAY))
        .thenReturn(
            Optional.of(
                rule(
                    MX_RULES,
                    "DIVIDEND_WITHHOLDING_MX",
                    "US",
                    "ANY",
                    "0.10",
                    "ON_NET_AFTER_FOREIGN")));

    ResolvedWithholding withholding =
        new DividendWithholdingRateResolver(rates, calculator).resolve("US", PAY);

    assertThat(withholding.fromRatebook()).isTrue();
    assertThat(withholding.condition()).isEqualTo("TREATY_W8BEN");
    assertThat(withholding.sourcePublicationId()).isEqualTo(US_RULES);
    assertThat(withholding.localPublicationId()).isEqualTo(MX_RULES);
    assertThat(withholding.rules()).hasSize(2);
    // GOOGL $0.20 x 1: EUA 0.02; México 10 % de 0.18 = 0.018; neto 0.162 (igual que antes).
    DividendTaxBreakdown tax =
        calculator.cashDividend(
            BigDecimal.ONE,
            new BigDecimal("0.20"),
            withholding.sourceRate(),
            withholding.localRate(),
            withholding.localOnGross());
    assertThat(tax.netReceived()).isEqualByComparingTo("0.162");
  }

  @Test
  void aMexicanDividendHasNoForeignWithholdingAndTenPercentOnTheGross() {
    when(rates.taxRule("MX", "DIVIDEND_WITHHOLDING_MX", "GENERAL", "MX", "PROFITS_FROM_2014", PAY))
        .thenReturn(
            Optional.of(
                rule(
                    MX_RULES,
                    "DIVIDEND_WITHHOLDING_MX",
                    "MX",
                    "PROFITS_FROM_2014",
                    "0.10",
                    "ON_GROSS_DIVIDEND")));

    ResolvedWithholding withholding =
        new DividendWithholdingRateResolver(rates, calculator).resolve("MX", PAY);

    assertThat(withholding.sourceRate()).isEqualByComparingTo("0");
    assertThat(withholding.localRate()).isEqualByComparingTo("0.10");
    assertThat(withholding.localOnGross()).isTrue();
    assertThat(withholding.condition()).isEqualTo("PROFITS_FROM_2014");
    assertThat(withholding.sourcePublicationId()).isNull();
  }

  @Test
  void withoutPublishedRulesTheConfiguredRatesStillApply() {
    when(rates.taxRule(anyString(), anyString(), anyString(), anyString(), anyString(), any()))
        .thenReturn(Optional.empty());

    ResolvedWithholding withholding =
        new DividendWithholdingRateResolver(rates, calculator).resolve("US", PAY);

    assertThat(withholding.fromRatebook()).isFalse();
    assertThat(withholding.sourceRate()).isEqualByComparingTo("0.10");
    assertThat(withholding.localRate()).isEqualByComparingTo("0.10");
    assertThat(withholding.localOnGross()).isFalse();
    assertThat(withholding.sourcePublicationId()).isNull();
  }

  @Test
  void aForeignRuleWithoutTheMexicanOneFallsBackEntirely() {
    when(rates.taxRule("US", "DIVIDEND_WITHHOLDING_SOURCE", "GENERAL", "US", "TREATY_W8BEN", PAY))
        .thenReturn(
            Optional.of(
                rule(
                    US_RULES,
                    "DIVIDEND_WITHHOLDING_SOURCE",
                    "US",
                    "TREATY_W8BEN",
                    "0.10",
                    "ON_GROSS_DIVIDEND")));
    when(rates.taxRule("MX", "DIVIDEND_WITHHOLDING_MX", "GENERAL", "US", "ANY", PAY))
        .thenReturn(Optional.empty());

    // Mezclar una regla publicada con una propiedad daría una cadena sin respaldo completo.
    assertThat(
            new DividendWithholdingRateResolver(rates, calculator)
                .resolve("US", PAY)
                .fromRatebook())
        .isFalse();
  }

  private static TaxRuleView rule(
      UUID publication,
      String concept,
      String counterparty,
      String condition,
      String rate,
      String basis) {
    return new TaxRuleView(
        publication,
        1,
        "TAX:" + concept + ":GENERAL:" + counterparty + ":" + condition,
        concept,
        "GENERAL",
        counterparty,
        condition,
        new BigDecimal(rate),
        basis,
        "PER_PAYMENT",
        LocalDate.of(2014, 1, 1),
        null,
        "LISR art. 140");
  }
}
