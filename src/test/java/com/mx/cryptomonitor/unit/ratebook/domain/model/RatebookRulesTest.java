package com.mx.cryptomonitor.unit.ratebook.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookValidationException;
import com.mx.cryptomonitor.ratebook.domain.model.FeeRuleLine;
import com.mx.cryptomonitor.ratebook.domain.model.PlanLine;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookDiff;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookDraft;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookRules;
import com.mx.cryptomonitor.ratebook.domain.model.TaxRuleLine;

/** ADR-0047 D4: reglas de un borrador del tarifario. */
class RatebookRulesTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
  private static final LocalDate FROM = LocalDate.of(2026, 11, 29);
  private static final Set<String> GBM_DOMAINS = Set.of("gbm.com");
  private static final Set<String> TAX_DOMAINS = Set.of("dof.gob.mx");
  private static final String GBM_URL =
      "https://gbm.com/faqs/que-comisiones-cobran-al-invertir-en-gbm";

  @Test
  void theGbmTieredScheduleIsValid() {
    assertThatCode(() -> validateFees(gbmTiers())).doesNotThrowAnyException();
  }

  @Test
  void aGapBetweenTiersIsRejected() {
    List<FeeRuleLine> tiers =
        List.of(
            gbm("0", true, "1000000", true, "0.0025"),
            // Falta (1M, 3M]: el siguiente empieza en 3M.
            gbm("3000000", false, null, true, "0.0015"));

    assertThatThrownBy(() -> validateFees(tiers))
        .isInstanceOf(RatebookValidationException.class)
        .satisfies(ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("hueco o traslape")));
  }

  @Test
  void aBoundaryIncludedOnBothSidesIsRejected() {
    // "De 1 millón a 5 millones": si los dos escalones incluyen 1M, el monto exacto es ambiguo.
    List<FeeRuleLine> tiers =
        List.of(
            gbm("0", true, "1000000", true, "0.0025"), gbm("1000000", true, null, true, "0.0020"));

    assertThatThrownBy(() -> validateFees(tiers))
        .satisfies(
            ex ->
                assertThat(errors(ex))
                    .anyMatch(e -> e.contains("exactamente uno de los dos escalones")));
  }

  @Test
  void aRateTypedAsAPercentageIsOutOfRange() {
    // "16" en lugar de "0.16".
    TaxRuleLine vat = tax("VAT_ON_BROKERAGE", "16", "ON_COMMISSION", "PER_TRANSACTION");

    assertThatThrownBy(() -> validateTax(List.of(vat)))
        .satisfies(ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("fuera de rango")));
  }

  @Test
  void theCedularIsrMustBeAnnual() {
    TaxRuleLine perSale =
        tax("ISR_CEDULAR_EQUITY", "0.10", "ON_ANNUAL_NET_GAIN", "PER_TRANSACTION");

    assertThatThrownBy(() -> validateTax(List.of(perSale)))
        .satisfies(ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("ISR cedular es anual")));
  }

  @Test
  void overlappingValidityOfTheSameRuleIsRejected() {
    TaxRuleLine a =
        new TaxRuleLine(
            "VAT_ON_BROKERAGE",
            "GENERAL",
            "ANY",
            "ANY",
            new BigDecimal("0.16"),
            "ON_COMMISSION",
            "PER_TRANSACTION",
            LocalDate.of(2010, 1, 1),
            null,
            "LIVA art. 1");
    TaxRuleLine b =
        new TaxRuleLine(
            "VAT_ON_BROKERAGE",
            "GENERAL",
            "ANY",
            "ANY",
            new BigDecimal("0.17"),
            "ON_COMMISSION",
            "PER_TRANSACTION",
            LocalDate.of(2027, 1, 1),
            null,
            "Reforma");

    assertThatThrownBy(() -> validateTax(List.of(a, b)))
        .satisfies(ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("vigencias traslapadas")));
  }

  @Test
  void closingTheOldRateBeforeTheNewOneIsValid() {
    TaxRuleLine until2027 =
        new TaxRuleLine(
            "VAT_ON_BROKERAGE",
            "GENERAL",
            "ANY",
            "ANY",
            new BigDecimal("0.16"),
            "ON_COMMISSION",
            "PER_TRANSACTION",
            LocalDate.of(2010, 1, 1),
            LocalDate.of(2027, 1, 1),
            "LIVA art. 1");
    TaxRuleLine from2027 =
        new TaxRuleLine(
            "VAT_ON_BROKERAGE",
            "GENERAL",
            "ANY",
            "ANY",
            new BigDecimal("0.17"),
            "ON_COMMISSION",
            "PER_TRANSACTION",
            LocalDate.of(2027, 1, 1),
            null,
            "Reforma");

    assertThatCode(() -> validateTax(List.of(until2027, from2027))).doesNotThrowAnyException();
  }

  @Test
  void aThirdPartyArticleIsNotEvidence() {
    RatebookDraft draft =
        new RatebookDraft(
            "Comparativa Bursanet vs GBM",
            "https://www.rankia.mx/blog/x",
            TODAY,
            null,
            null,
            null,
            List.of(),
            gbmTiers(),
            List.of(new PlanLine("STANDARD", "GBM Trading MX", "ANY")));

    assertThatThrownBy(
            () ->
                RatebookRules.validate(
                    RatebookKind.BROKER_FEES, "GBM", draft, TODAY, GBM_DOMAINS, null))
        .satisfies(ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("dominio oficial")));
  }

  @Test
  void htmlInATextFieldIsRejected() {
    RatebookDraft draft =
        new RatebookDraft(
            "<script>alert(1)</script>",
            GBM_URL,
            TODAY,
            null,
            null,
            null,
            List.of(),
            gbmTiers(),
            List.of(new PlanLine("STANDARD", "GBM Trading MX", "ANY")));

    assertThatThrownBy(
            () ->
                RatebookRules.validate(
                    RatebookKind.BROKER_FEES, "GBM", draft, TODAY, GBM_DOMAINS, null))
        .satisfies(
            ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("caracteres no permitidos")));
  }

  @Test
  void mexicanVatOnAUsMarketIsRejected() {
    FeeRuleLine ibkrWithVat =
        new FeeRuleLine(
            "STANDARD",
            "US_EQUITY",
            "ANY",
            "COMMISSION_PER_SHARE",
            "ANY",
            "ANY",
            "NONE",
            null,
            null,
            true,
            null,
            true,
            new BigDecimal("0.005"),
            null,
            new BigDecimal("1.00"),
            new BigDecimal("0.01"),
            "USD",
            "HALF_UP_2",
            true,
            "RAW",
            FROM,
            null);

    assertThatThrownBy(() -> validateFees(List.of(ibkrWithVat)))
        .satisfies(
            ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("IVA mexicano solo aplica")));
  }

  @Test
  void aRetroactiveChangeNeedsAReason() {
    List<TaxRuleLine> current =
        List.of(tax("VAT_ON_BROKERAGE", "0.16", "ON_COMMISSION", "PER_TRANSACTION"));
    // La misma regla, desde la misma fecha pasada, con otra tasa: reescribe lo que ya rigió.
    TaxRuleLine changed =
        new TaxRuleLine(
            "VAT_ON_BROKERAGE",
            "GENERAL",
            "ANY",
            "ANY",
            new BigDecimal("0.15"),
            "ON_COMMISSION",
            "PER_TRANSACTION",
            LocalDate.of(2010, 1, 1),
            null,
            "LIVA art. 1");
    RatebookDiff diff =
        RatebookDiff.between(current, List.of(), List.of(changed), List.of(), TODAY);

    assertThat(diff.retroactive()).isTrue();
    assertThatThrownBy(
            () ->
                RatebookRules.validate(
                    RatebookKind.TAX_RULES,
                    "MX",
                    taxDraft(List.of(changed), null),
                    TODAY,
                    TAX_DOMAINS,
                    diff))
        .satisfies(ex -> assertThat(errors(ex)).anyMatch(e -> e.contains("retroactiveReason")));
    assertThatCode(
            () ->
                RatebookRules.validate(
                    RatebookKind.TAX_RULES,
                    "MX",
                    taxDraft(List.of(changed), "Corrección de captura confirmada con el DOF"),
                    TODAY,
                    TAX_DOMAINS,
                    diff))
        .doesNotThrowAnyException();
  }

  @Test
  void closingARuleInTheFutureIsNotRetroactive() {
    List<TaxRuleLine> current =
        List.of(tax("VAT_ON_BROKERAGE", "0.16", "ON_COMMISSION", "PER_TRANSACTION"));
    TaxRuleLine closed =
        new TaxRuleLine(
            "VAT_ON_BROKERAGE",
            "GENERAL",
            "ANY",
            "ANY",
            new BigDecimal("0.16"),
            "ON_COMMISSION",
            "PER_TRANSACTION",
            LocalDate.of(2010, 1, 1),
            LocalDate.of(2027, 1, 1),
            "LIVA art. 1");
    TaxRuleLine next =
        new TaxRuleLine(
            "VAT_ON_BROKERAGE",
            "GENERAL",
            "ANY",
            "ANY",
            new BigDecimal("0.17"),
            "ON_COMMISSION",
            "PER_TRANSACTION",
            LocalDate.of(2027, 1, 1),
            null,
            "Reforma");

    RatebookDiff diff =
        RatebookDiff.between(current, List.of(), List.of(closed, next), List.of(), TODAY);

    assertThat(diff.retroactive()).isFalse();
    assertThat(diff.added()).hasSize(2);
    assertThat(diff.removed()).hasSize(1);
  }

  @Test
  void theFirstPublicationIsNeverRetroactive() {
    RatebookDiff diff =
        RatebookDiff.between(
            List.of(),
            List.of(),
            List.of(tax("VAT_ON_BROKERAGE", "0.16", "ON_COMMISSION", "PER_TRANSACTION")),
            List.of(),
            TODAY);

    assertThat(diff.retroactive()).isFalse();
  }

  // ── Datos ───────────────────────────────────────────────────────────────────

  private static void validateFees(List<FeeRuleLine> fees) {
    RatebookDraft draft =
        new RatebookDraft(
            "GBM FAQ comisiones",
            GBM_URL,
            TODAY,
            null,
            null,
            null,
            List.of(),
            fees,
            List.of(new PlanLine("STANDARD", "GBM Trading MX", "MX_RESIDENTS_ONLY")));
    RatebookRules.validate(RatebookKind.BROKER_FEES, "GBM", draft, TODAY, GBM_DOMAINS, null);
  }

  private static void validateTax(List<TaxRuleLine> rules) {
    RatebookRules.validate(
        RatebookKind.TAX_RULES, "MX", taxDraft(rules, null), TODAY, TAX_DOMAINS, null);
  }

  private static RatebookDraft taxDraft(List<TaxRuleLine> rules, String retroactiveReason) {
    return new RatebookDraft(
        "LIVA art. 1",
        "https://www.dof.gob.mx/",
        TODAY,
        null,
        null,
        retroactiveReason,
        rules,
        List.of(),
        List.of());
  }

  private static List<FeeRuleLine> gbmTiers() {
    return List.of(
        gbm("0", true, "1000000", true, "0.0025"),
        gbm("1000000", false, "3000000", true, "0.0020"),
        gbm("3000000", false, "5000000", true, "0.0015"),
        gbm("5000000", false, "10000000", true, "0.00125"),
        gbm("10000000", false, null, true, "0.0010"));
  }

  private static FeeRuleLine gbm(
      String lower, boolean lowerInclusive, String upper, boolean upperInclusive, String rate) {
    return new FeeRuleLine(
        "STANDARD",
        "MX_BMV",
        "ANY",
        "COMMISSION_PCT",
        "ANY",
        "ANY",
        "AVG_TRADED_3M",
        "MXN",
        new BigDecimal(lower),
        lowerInclusive,
        upper == null ? null : new BigDecimal(upper),
        upperInclusive,
        new BigDecimal(rate),
        null,
        null,
        null,
        "MXN",
        "TRUNCATE_2",
        true,
        "RAW",
        FROM,
        null);
  }

  private static TaxRuleLine tax(String concept, String rate, String basis, String period) {
    return new TaxRuleLine(
        concept,
        "GENERAL",
        "ANY",
        "ANY",
        new BigDecimal(rate),
        basis,
        period,
        LocalDate.of(2010, 1, 1),
        null,
        "LIVA art. 1");
  }

  private static List<String> errors(Throwable ex) {
    return ((RatebookValidationException) ex).getErrors();
  }
}
