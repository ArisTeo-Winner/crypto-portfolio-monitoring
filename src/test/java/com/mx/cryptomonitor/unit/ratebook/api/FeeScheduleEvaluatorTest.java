package com.mx.cryptomonitor.unit.ratebook.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.mx.cryptomonitor.ratebook.api.FeeScheduleEvaluator;
import com.mx.cryptomonitor.ratebook.api.FeeScheduleEvaluator.FeeQuote;
import com.mx.cryptomonitor.ratebook.api.FeeScheduleEvaluator.Order;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.FeeRuleView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionBreakdown;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionSide;
import com.mx.cryptomonitor.transaction.domain.friction.GbmFrictionCalculator;

/** ADR-0047 D6: la tarifa como datos da los mismos montos que los tarifarios de cada broker. */
class FeeScheduleEvaluatorTest {

  private static final UUID FEES = UUID.fromString("a0470000-0000-4000-8000-000000000003");
  private static final UUID TAX = UUID.fromString("a0470000-0000-4000-8000-000000000001");
  private static final LocalDate FROM = LocalDate.of(2026, 11, 29);
  private static final TaxRuleView VAT =
      new TaxRuleView(
          TAX,
          1,
          "TAX:VAT_ON_BROKERAGE:GENERAL:ANY:ANY",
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

  // ── GBM: misma regla que GbmFrictionCalculator ──────────────────────────────

  @ParameterizedTest(name = "{0} x {1}")
  @CsvSource({"10, 154.83", "3, 87.105", "1, 1548.30", "250, 19.99", "7, 1033.333", "0.5, 3999.99"})
  void theGbmScheduleAsDataMatchesTheHardcodedCalculatorToTheCent(String qty, String price) {
    BigDecimal quantity = new BigDecimal(qty);
    BigDecimal unitPrice = new BigDecimal(price);
    FrictionBreakdown hardcoded =
        new GbmFrictionCalculator()
            .mexicanEquity(FrictionSide.BUY, quantity, unitPrice, new BigDecimal("0.0025"), null);

    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            gbm(), BigDecimal.ZERO, new Order(quantity, unitPrice), VAT, null);

    assertThat(quote.commission()).isEqualByComparingTo(hardcoded.brokerCommission());
    assertThat(quote.vat()).isEqualByComparingTo(hardcoded.brokerIva());
    assertThat(quote.grossAmount()).isEqualByComparingTo(hardcoded.grossAmount());
    assertThat(quote.complete()).isTrue();
  }

  @Test
  void theGbmCommissionIsTruncatedButTheVatUsesTheFullCommission() {
    // 10 x 154.83 = 1548.30; comisión 3.87075 → 3.87; IVA 3.87075 x 0.16 = 0.61932 → 0.62.
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            gbm(), BigDecimal.ZERO, new Order(BigDecimal.TEN, new BigDecimal("154.83")), VAT, null);

    assertThat(quote.commission()).isEqualByComparingTo("3.87");
    assertThat(quote.vat()).isEqualByComparingTo("0.62");
    assertThat(quote.appliedCommissionRate()).isEqualByComparingTo("0.0025");
    assertThat(quote.appliedVatRate()).isEqualByComparingTo("0.16");
    assertThat(quote.feePublicationId()).isEqualTo(FEES);
    assertThat(quote.taxPublicationId()).isEqualTo(TAX);
    assertThat(quote.appliedRules())
        .extracting(FeeScheduleEvaluator.AppliedRule::ruleKey)
        .containsExactly(gbm().get(0).ruleKey(), VAT.ruleKey());
  }

  @ParameterizedTest(name = "promedio {0} MXN → {1}")
  @CsvSource({
    "0, 0.0025",
    "1000000, 0.0025",
    "1000000.01, 0.0020",
    "2350000, 0.0020",
    "3000000, 0.0020",
    "7500000, 0.00125",
    "25000000, 0.0010"
  })
  void theGbmTierFollowsTheThreeMonthAverage(String metric, String expectedRate) {
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            gbm(),
            new BigDecimal(metric),
            new Order(BigDecimal.ONE, new BigDecimal("1000")),
            VAT,
            null);

    assertThat(quote.appliedCommissionRate()).isEqualByComparingTo(expectedRate);
  }

  @Test
  void anUnknownMetricUsesTheFirstTierAndSaysSo() {
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            gbm(), null, new Order(BigDecimal.ONE, new BigDecimal("1000")), VAT, null);

    assertThat(quote.appliedCommissionRate()).isEqualByComparingTo("0.0025");
    assertThat(quote.warnings()).contains(FeeScheduleEvaluator.TIER_METRIC_UNKNOWN);
  }

  @Test
  void theRatePrintedOnTheConfirmationWinsOverTheTier() {
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            gbm(),
            null,
            new Order(BigDecimal.TEN, new BigDecimal("154.83")),
            VAT,
            new BigDecimal("0.0020"));

    // 1548.30 x 0.0020 = 3.0966 → 3.09; IVA 3.0966 x 0.16 = 0.495456 → 0.50.
    assertThat(quote.commission()).isEqualByComparingTo("3.09");
    assertThat(quote.vat()).isEqualByComparingTo("0.50");
    assertThat(quote.warnings())
        .contains(FeeScheduleEvaluator.RATE_OVERRIDDEN)
        .doesNotContain(FeeScheduleEvaluator.TIER_METRIC_UNKNOWN);
  }

  @Test
  void withoutAPublishedVatRuleTheVatIsNotInvented() {
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            gbm(),
            BigDecimal.ZERO,
            new Order(BigDecimal.TEN, new BigDecimal("154.83")),
            null,
            null);

    assertThat(quote.commission()).isEqualByComparingTo("3.87");
    assertThat(quote.vat()).isNull();
    assertThat(quote.warnings()).contains(FeeScheduleEvaluator.VAT_RULE_MISSING);
    assertThat(quote.complete()).isFalse();
  }

  // ── Actinver: redondeo a la mitad y IVA sobre la comisión redondeada ────────

  @Test
  void actinverRoundsHalfUpAndChargesVatOnTheRoundedCommission() {
    // 100 x 47.37 = 4737; 4737 x 0.0025 = 11.8425 → 11.84; IVA 11.84 x 0.16 = 1.8944 → 1.89.
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            actinver(),
            new BigDecimal("400000"),
            new Order(new BigDecimal("100"), new BigDecimal("47.37")),
            VAT,
            null);

    assertThat(quote.commission()).isEqualByComparingTo("11.84");
    assertThat(quote.vat()).isEqualByComparingTo("1.89");
  }

  // ── IBKR: por acción, mínimo por orden y tope del 1 % ───────────────────────

  @ParameterizedTest(name = "{0} acciones a {1} USD → {2}")
  @CsvSource({
    "1000, 50, 3.50", // 1000 x 0.0035
    "100, 50, 0.35", // 0.35 = mínimo
    "10, 20, 0.35", // 0.035 sube al mínimo 0.35; el tope (2.00) no lo alcanza
    "10, 2, 0.20" // el mínimo 0.35 pasa del 1 % de 20 USD: gana el tope
  })
  void ibkrTieredChargesPerShareWithMinimumAndCap(String qty, String price, String expected) {
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            ibkrTiered(),
            new BigDecimal("1000"),
            new Order(new BigDecimal(qty), new BigDecimal(price)),
            VAT,
            null);

    assertThat(quote.commission()).isEqualByComparingTo(expected);
    assertThat(quote.vat()).as("sin IVA mexicano fuera de México").isEqualByComparingTo("0");
    assertThat(quote.warnings()).contains(FeeScheduleEvaluator.PASS_THROUGH_NOT_ESTIMATED);
    assertThat(quote.complete()).as("los cargos de bolsa y regulatorios no se estiman").isFalse();
  }

  @Test
  void ibkrFixedAppliesItsOneDollarMinimum() {
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            List.of(ibkr("PRO_FIXED", "NONE", null, null, null, "0.005", "1.00")),
            null,
            new Order(new BigDecimal("100"), new BigDecimal("50")),
            VAT,
            null);

    assertThat(quote.commission()).isEqualByComparingTo("1.00");
    assertThat(quote.warnings()).isEmpty();
  }

  // ── Bitso: maker/taker por volumen de 30 días ───────────────────────────────

  @Test
  void bitsoChargesTheTakerRateOfTheVolumeTier() {
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            bitso("TAKER"),
            new BigDecimal("50000"),
            new Order(BigDecimal.ONE, new BigDecimal("10000")),
            VAT,
            null);

    assertThat(quote.appliedCommissionRate()).isEqualByComparingTo("0.0076");
    assertThat(quote.commission()).isEqualByComparingTo("76.00");
  }

  @Test
  void bitsoTierBoundaryBelongsToTheUpperTier() {
    // "Menos de 20,000" y "de 20,000 a 100,000": 20,000 exacto ya es el segundo escalón.
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            bitso("MAKER"),
            new BigDecimal("20000"),
            new Order(BigDecimal.ONE, new BigDecimal("10000")),
            VAT,
            null);

    assertThat(quote.appliedCommissionRate()).isEqualByComparingTo("0.0059");
  }

  // ── Datos (como la carga inicial de V2026_11_29_03) ─────────────────────────

  private static List<FeeRuleView> gbm() {
    return List.of(
        pct("GBM", "AVG_TRADED_3M", "0", true, "1000000", true, "0.0025", "TRUNCATE_2", "RAW"),
        pct(
            "GBM",
            "AVG_TRADED_3M",
            "1000000",
            false,
            "3000000",
            true,
            "0.0020",
            "TRUNCATE_2",
            "RAW"),
        pct(
            "GBM",
            "AVG_TRADED_3M",
            "3000000",
            false,
            "5000000",
            true,
            "0.0015",
            "TRUNCATE_2",
            "RAW"),
        pct(
            "GBM",
            "AVG_TRADED_3M",
            "5000000",
            false,
            "10000000",
            true,
            "0.00125",
            "TRUNCATE_2",
            "RAW"),
        pct("GBM", "AVG_TRADED_3M", "10000000", false, null, true, "0.0010", "TRUNCATE_2", "RAW"));
  }

  private static List<FeeRuleView> actinver() {
    String basis = "SUM_TRADED_30_BUSINESS_DAYS";
    return List.of(
        pct("ACT", basis, "0", true, "1000000", true, "0.0025", "HALF_UP_2", "ROUNDED"),
        pct("ACT", basis, "1000000", false, "5000000", true, "0.0020", "HALF_UP_2", "ROUNDED"),
        pct("ACT", basis, "5000000", false, "10000000", true, "0.0015", "HALF_UP_2", "ROUNDED"),
        pct("ACT", basis, "10000000", false, null, true, "0.0010", "HALF_UP_2", "ROUNDED"));
  }

  private static List<FeeRuleView> ibkrTiered() {
    List<FeeRuleView> lines = new ArrayList<>();
    lines.add(ibkr("PRO_TIERED", "SHARES_MONTH", "0", "300000", true, "0.0035", "0.35"));
    lines.add(ibkr("PRO_TIERED", "SHARES_MONTH", "300000", "3000000", false, "0.0020", "0.35"));
    lines.add(ibkr("PRO_TIERED", "SHARES_MONTH", "3000000", null, false, "0.0015", "0.35"));
    lines.add(
        new FeeRuleView(
            FEES,
            1,
            "FEE:PRO_TIERED:US_EQUITY:ANY:PASS_THROUGH:ANY:ANY:NONE:-..-",
            "PRO_TIERED",
            "US_EQUITY",
            "ANY",
            "PASS_THROUGH",
            "ANY",
            "ANY",
            "NONE",
            null,
            null,
            true,
            null,
            true,
            null,
            null,
            null,
            null,
            "USD",
            "HALF_UP_2",
            false,
            null,
            FROM,
            null));
    return lines;
  }

  private static List<FeeRuleView> bitso(String role) {
    boolean taker = "TAKER".equals(role);
    return List.of(
        crypto(role, "0", true, "20000", false, taker ? "0.0078" : "0.0060"),
        crypto(role, "20000", true, "100000", true, taker ? "0.0076" : "0.0059"),
        crypto(role, "100000", false, null, true, taker ? "0.00741" : "0.0057"));
  }

  private static FeeRuleView pct(
      String plan,
      String basis,
      String lower,
      boolean lowerInc,
      String upper,
      boolean upperInc,
      String rate,
      String rounding,
      String vatBase) {
    return new FeeRuleView(
        FEES,
        1,
        "FEE:STANDARD:MX_BMV:ANY:COMMISSION_PCT:ANY:ANY:" + basis + ":" + lower + ".." + upper,
        "STANDARD",
        "MX_BMV",
        "ANY",
        "COMMISSION_PCT",
        "ANY",
        "ANY",
        basis,
        "MXN",
        new BigDecimal(lower),
        lowerInc,
        upper == null ? null : new BigDecimal(upper),
        upperInc,
        new BigDecimal(rate),
        null,
        null,
        null,
        "MXN",
        rounding,
        true,
        vatBase,
        FROM,
        null);
  }

  private static FeeRuleView ibkr(
      String plan,
      String basis,
      String lower,
      String upper,
      Boolean lowerInc,
      String rate,
      String min) {
    boolean tiered = !"NONE".equals(basis);
    return new FeeRuleView(
        FEES,
        1,
        "FEE:" + plan + ":US_EQUITY:ANY:COMMISSION_PER_SHARE:ANY:ANY:" + basis + ":" + lower,
        plan,
        "US_EQUITY",
        "ANY",
        "COMMISSION_PER_SHARE",
        "ANY",
        "ANY",
        basis,
        tiered ? "SHARES" : null,
        lower == null ? null : new BigDecimal(lower),
        lowerInc == null || lowerInc,
        upper == null ? null : new BigDecimal(upper),
        true,
        new BigDecimal(rate),
        null,
        new BigDecimal(min),
        new BigDecimal("0.01"),
        "USD",
        "HALF_UP_2",
        false,
        null,
        FROM,
        null);
  }

  private static FeeRuleView crypto(
      String role, String lower, boolean lowerInc, String upper, boolean upperInc, String rate) {
    return new FeeRuleView(
        FEES,
        1,
        "FEE:STANDARD:CRYPTO_MXN:CRYPTO:COMMISSION_PCT:ANY:" + role + ":VOLUME_30D:" + lower,
        "STANDARD",
        "CRYPTO_MXN",
        "CRYPTO",
        "COMMISSION_PCT",
        "ANY",
        role,
        "VOLUME_30D",
        "MXN",
        new BigDecimal(lower),
        lowerInc,
        upper == null ? null : new BigDecimal(upper),
        upperInc,
        new BigDecimal(rate),
        null,
        null,
        null,
        "MXN",
        "HALF_UP_2",
        false,
        null,
        FROM,
        null);
  }
}
