package com.mx.cryptomonitor.unit.transaction.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.FeeRuleView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.PlanView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.transaction.application.dto.request.FeeQuoteQuery;
import com.mx.cryptomonitor.transaction.application.dto.response.FeeQuoteResponse;
import com.mx.cryptomonitor.transaction.application.service.BrokerFeeQuoteService;
import com.mx.cryptomonitor.transaction.application.service.RateStampService;
import com.mx.cryptomonitor.transaction.application.service.RatebookFrictionService;
import com.mx.cryptomonitor.transaction.application.service.RatebookFrictionService.PricedFriction;
import com.mx.cryptomonitor.transaction.application.service.TierMetricService;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionBreakdown;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionRates;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionSide;
import com.mx.cryptomonitor.transaction.domain.friction.GbmFrictionCalculator;
import com.mx.cryptomonitor.transaction.domain.friction.ManualIvaPolicy;
import com.mx.cryptomonitor.transaction.domain.model.RateStamp;

/**
 * ADR-0047 F2: la fricción de GBM con la tarifa publicada, el escalón del usuario y la convivencia
 * con las propiedades mientras no haya versión publicada (D8.2).
 */
@ExtendWith(MockitoExtension.class)
class RatebookFrictionServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID FEES = UUID.fromString("a0470000-0000-4000-8000-000000000003");
  private static final UUID TAX = UUID.fromString("a0470000-0000-4000-8000-000000000001");
  private static final LocalDate FROM = LocalDate.of(2026, 11, 29);
  private static final OffsetDateTime TRADE =
      OffsetDateTime.of(2026, 12, 3, 16, 0, 0, 0, ZoneOffset.UTC);
  private static final LocalDate TRADE_DAY = LocalDate.of(2026, 12, 3);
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

  @Mock private RateQueryPort rates;
  @Mock private TierMetricService tiers;
  @Mock private RateStampService stamps;

  private BrokerFeeQuoteService quotes;
  private RatebookFrictionService service;
  // Una tasa configurada distinta para distinguir el respaldo del tarifario.
  private final GbmFrictionCalculator calculator =
      new GbmFrictionCalculator(
          new FrictionRates(
              new BigDecimal("0.0030"), new BigDecimal("0.16"), new BigDecimal("0.05")));

  @BeforeEach
  void setUp() {
    quotes = new BrokerFeeQuoteService(rates, tiers);
    service = new RatebookFrictionService(quotes, calculator, stamps);
    lenient()
        .when(rates.resolveBroker(anyString()))
        .thenAnswer(inv -> Optional.of(inv.getArgument(0)));
    lenient()
        .when(rates.plans("GBM"))
        .thenReturn(List.of(new PlanView("STANDARD", "GBM Trading MX", "MX_RESIDENTS_ONLY")));
  }

  @Test
  void withAPublishedScheduleTheCommissionFollowsTheUsersTier() {
    publishGbm();
    when(tiers.metric(USER, "GBM", "AVG_TRADED_3M", "MXN", TRADE_DAY))
        .thenReturn(Optional.of(new BigDecimal("2350000")));

    PricedFriction priced =
        service.priceGbmMexicanEquity(
            USER,
            FrictionSide.BUY,
            BigDecimal.TEN,
            new BigDecimal("154.83"),
            null,
            null,
            "BMV",
            TRADE);

    // 1548.30 x 0.20 % = 3.0966 → 3.09; IVA 3.0966 x 16 % = 0.495456 → 0.50.
    assertThat(priced.breakdown().brokerCommission()).isEqualByComparingTo("3.09");
    assertThat(priced.breakdown().brokerIva()).isEqualByComparingTo("0.50");
    assertThat(priced.breakdown().finalNetCost()).isEqualByComparingTo("1551.89");
    RateStamp stamp = priced.stamp();
    assertThat(stamp.commissionRate()).isEqualByComparingTo("0.0020");
    assertThat(stamp.vatRate()).isEqualByComparingTo("0.16");
    assertThat(stamp.feePublicationId()).isEqualTo(FEES);
    assertThat(stamp.taxPublicationId()).isEqualTo(TAX);
    assertThat(stamp.appliedOn()).isEqualTo(TRADE_DAY);
    assertThat(stamp.rules())
        .extracting(RateStamp.AppliedRule::publicationId)
        .containsExactly(FEES, TAX);
  }

  @Test
  void theConfirmationRateWinsAndOnlyTheVatRuleCountsAsUsed() {
    publishGbm();
    when(tiers.metric(any(), anyString(), anyString(), anyString(), any()))
        .thenReturn(Optional.of(BigDecimal.ZERO));

    PricedFriction priced =
        service.priceGbmMexicanEquity(
            USER,
            FrictionSide.BUY,
            BigDecimal.TEN,
            new BigDecimal("154.83"),
            new BigDecimal("0.0020"),
            new BigDecimal("1551.89"),
            "BMV",
            TRADE);

    assertThat(priced.breakdown().brokerCommission()).isEqualByComparingTo("3.09");
    assertThat(priced.breakdown().reviewStatus().name()).isEqualTo("OK");
    assertThat(priced.stamp().feePublicationId()).as("la tasa vino del comprobante").isNull();
    assertThat(priced.stamp().rules())
        .extracting(RateStamp.AppliedRule::publicationId)
        .containsExactly(TAX);
  }

  @Test
  void withoutAPublishedScheduleTheConfiguredRatesStillApply() {
    when(rates.feeSchedule(
            eq("GBM"), eq("STANDARD"), anyString(), anyString(), anyString(), anyString(), any()))
        .thenReturn(List.of());

    PricedFriction priced =
        service.priceGbmMexicanEquity(
            USER,
            FrictionSide.BUY,
            BigDecimal.TEN,
            new BigDecimal("154.83"),
            null,
            null,
            "BMV",
            TRADE);

    FrictionBreakdown legacy =
        calculator.mexicanEquity(
            FrictionSide.BUY, BigDecimal.TEN, new BigDecimal("154.83"), null, null);
    assertThat(priced.breakdown()).isEqualTo(legacy);
    assertThat(priced.stamp()).as("nada salió del tarifario ni del comprobante").isNull();
  }

  @Test
  void aSicTradeUsesTheBmvScheduleWhenTheVersionDoesNotSeparateThem() {
    publishGbm();
    when(tiers.metric(any(), anyString(), anyString(), anyString(), any()))
        .thenReturn(Optional.empty());

    PricedFriction priced =
        service.priceGbmMexicanEquity(
            USER,
            FrictionSide.SELL,
            BigDecimal.ONE,
            new BigDecimal("1000"),
            null,
            null,
            "SIC",
            TRADE);

    assertThat(priced.stamp().feePublicationId()).isEqualTo(FEES);
    verify(rates).feeSchedule("GBM", "STANDARD", "MX_SIC", "STOCK", "SELL", "ANY", TRADE_DAY);
  }

  @Test
  void theVatCapIsThePublishedGeneralRateOrTheLegalOne() {
    when(rates.taxRule("MX", "VAT_ON_BROKERAGE", "GENERAL", "ANY", "ANY", TRADE_DAY))
        .thenReturn(Optional.of(VAT));
    assertThat(service.maxVatRate(TRADE)).isEqualByComparingTo("0.16");

    when(rates.taxRule("MX", "VAT_ON_BROKERAGE", "GENERAL", "ANY", "ANY", TRADE_DAY))
        .thenReturn(Optional.empty());
    assertThat(service.maxVatRate(TRADE)).isEqualByComparingTo(ManualIvaPolicy.MAX_IVA_RATE);
  }

  @Test
  void ibkrNeedsAPlanBecauseItHasSeveral() {
    when(rates.plans("IBKR"))
        .thenReturn(
            List.of(
                new PlanView("PRO_TIERED", "IBKR Pro escalonada", "ANY"),
                new PlanView("PRO_FIXED", "IBKR Pro fija", "ANY"),
                new PlanView("LITE", "IBKR Lite", "US_RESIDENTS_ONLY")));

    FeeQuoteResponse response =
        quotes.quote(
            USER,
            new FeeQuoteQuery(
                "IBKR",
                null,
                "US_EQUITY",
                null,
                "BUY",
                null,
                BigDecimal.TEN,
                BigDecimal.TEN,
                TRADE_DAY));

    assertThat(response.available()).isFalse();
    assertThat(response.reason()).isEqualTo("PLAN_REQUIRED");
    verify(rates, never()).feeSchedule(any(), any(), any(), any(), any(), any(), any());
  }

  private void publishGbm() {
    when(rates.feeSchedule(
            eq("GBM"), eq("STANDARD"), anyString(), anyString(), anyString(), anyString(), any()))
        .thenAnswer(inv -> "MX_BMV".equals(inv.getArgument(2)) ? gbm() : List.of());
    when(rates.taxRule("MX", "VAT_ON_BROKERAGE", "GENERAL", "ANY", "ANY", TRADE_DAY))
        .thenReturn(Optional.of(VAT));
  }

  private static List<FeeRuleView> gbm() {
    return List.of(
        tier("0", true, "1000000", "0.0025"),
        tier("1000000", false, "3000000", "0.0020"),
        tier("3000000", false, null, "0.0015"));
  }

  private static FeeRuleView tier(String lower, boolean lowerInc, String upper, String rate) {
    return new FeeRuleView(
        FEES,
        1,
        "FEE:STANDARD:MX_BMV:ANY:COMMISSION_PCT:ANY:ANY:AVG_TRADED_3M:" + lower + ".." + upper,
        "STANDARD",
        "MX_BMV",
        "ANY",
        "COMMISSION_PCT",
        "ANY",
        "ANY",
        "AVG_TRADED_3M",
        "MXN",
        new BigDecimal(lower),
        lowerInc,
        upper == null ? null : new BigDecimal(upper),
        true,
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
}
