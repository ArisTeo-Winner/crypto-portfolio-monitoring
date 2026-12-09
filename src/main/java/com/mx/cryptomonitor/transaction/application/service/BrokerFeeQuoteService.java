package com.mx.cryptomonitor.transaction.application.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.ratebook.api.FeeScheduleEvaluator;
import com.mx.cryptomonitor.ratebook.api.FeeScheduleEvaluator.FeeQuote;
import com.mx.cryptomonitor.ratebook.api.FeeScheduleEvaluator.Order;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.FeeRuleView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.PlanView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.transaction.application.dto.request.FeeQuoteQuery;
import com.mx.cryptomonitor.transaction.application.dto.response.FeeQuoteResponse;
import com.mx.cryptomonitor.transaction.application.port.in.QuoteBrokerFeeUseCase;
import com.mx.cryptomonitor.transaction.domain.model.RateStamp;

import lombok.RequiredArgsConstructor;

/**
 * Cotiza comisión e IVA con el tarifario publicado (ADR-0047 D6): pide la tarifa a {@code
 * ratebook}, calcula el escalón con las operaciones del usuario y evalúa. Vacío si no hay tarifa
 * publicada o no se puede saber el plan: no se inventa una tasa.
 */
@Service
@RequiredArgsConstructor
public class BrokerFeeQuoteService implements QuoteBrokerFeeUseCase {

  static final String MX = "MX";
  static final String VAT = "VAT_ON_BROKERAGE";
  static final String GENERAL = "GENERAL";
  static final String ANY = "ANY";

  private static final ZoneId BUSINESS_ZONE = ZoneId.of("America/Mexico_City");

  private final RateQueryPort rates;
  private final TierMetricService tiers;

  @Override
  public FeeQuoteResponse quote(UUID userId, FeeQuoteQuery query) {
    LocalDate date = query.tradeDate() != null ? query.tradeDate() : LocalDate.now(BUSINESS_ZONE);
    Optional<PricedQuote> priced =
        quote(
            new QuoteRequest(
                userId,
                query.broker(),
                query.plan(),
                query.market(),
                query.instrument(),
                query.side(),
                query.liquidityRole(),
                query.quantity(),
                query.unitPrice(),
                date,
                null));
    if (priced.isEmpty()) {
      return FeeQuoteResponse.unavailable(
          unavailableReason(query), query.broker(), query.market(), date);
    }
    PricedQuote result = priced.get();
    FeeQuote quote = result.quote();
    return new FeeQuoteResponse(
        true,
        null,
        result.brokerCode(),
        result.planCode(),
        query.market(),
        quote.currency(),
        date,
        quote.grossAmount(),
        quote.commission(),
        quote.vat(),
        quote.regulatoryFees(),
        quote.appliedCommissionRate(),
        quote.appliedVatRate(),
        result.tierMetric(),
        quote.feePublicationId(),
        quote.feeVersion(),
        quote.complete(),
        quote.warnings());
  }

  private String unavailableReason(FeeQuoteQuery query) {
    boolean planMissing = query.plan() == null || query.plan().isBlank();
    boolean severalPlans =
        rates.resolveBroker(query.broker()).map(code -> rates.plans(code).size() > 1).orElse(false);
    return planMissing && severalPlans ? "PLAN_REQUIRED" : "NO_PUBLISHED_SCHEDULE";
  }

  /**
   * @param plan plan del usuario; null = el único plan del broker que no exige residencia en EUA
   *     (hasta que exista la cuenta de broker del usuario, F3)
   * @param commissionRateOverride tasa impresa en el comprobante; manda sobre el escalón
   */
  public record QuoteRequest(
      UUID userId,
      String broker,
      String plan,
      String market,
      String instrument,
      String side,
      String liquidityRole,
      BigDecimal quantity,
      BigDecimal unitPrice,
      LocalDate tradeDate,
      BigDecimal commissionRateOverride) {}

  /**
   * @param tierMetric escalón calculado del usuario; null si no se pudo calcular
   * @param tierRate tasa que correspondía al escalón calculado (para avisar si el comprobante cobró
   *     otra)
   * @param stamp lo que se sella en la operación
   */
  public record PricedQuote(
      FeeQuote quote,
      String brokerCode,
      String planCode,
      BigDecimal tierMetric,
      BigDecimal tierRate,
      RateStamp stamp) {}

  public Optional<PricedQuote> quote(QuoteRequest request) {
    if (request.broker() == null || request.tradeDate() == null) {
      return Optional.empty();
    }
    Optional<String> brokerCode = rates.resolveBroker(request.broker());
    Optional<String> plan = brokerCode.flatMap(code -> planOf(code, request.plan()));
    if (brokerCode.isEmpty() || plan.isEmpty()) {
      return Optional.empty();
    }
    List<FeeRuleView> schedule =
        rates.feeSchedule(
            brokerCode.get(),
            plan.get(),
            request.market(),
            request.instrument(),
            request.side(),
            request.liquidityRole(),
            request.tradeDate());
    if (schedule.isEmpty()) {
      return Optional.empty();
    }
    BigDecimal metric = tierMetric(request, brokerCode.get(), schedule);
    TaxRuleView vatRule =
        schedule.stream().anyMatch(FeeRuleView::vatApplies)
            ? rates.taxRule(MX, VAT, GENERAL, ANY, ANY, request.tradeDate()).orElse(null)
            : null;
    Order order = new Order(request.quantity(), request.unitPrice());
    FeeQuote quote =
        FeeScheduleEvaluator.evaluate(
            schedule, metric, order, vatRule, request.commissionRateOverride());
    BigDecimal tierRate =
        request.commissionRateOverride() == null
            ? quote.appliedCommissionRate()
            : metric == null
                ? null
                : FeeScheduleEvaluator.evaluate(schedule, metric, order, vatRule, null)
                    .appliedCommissionRate();
    return Optional.of(
        new PricedQuote(
            quote,
            brokerCode.get(),
            plan.get(),
            metric,
            tierRate,
            stampOf(quote, request.commissionRateOverride() != null, request.tradeDate())));
  }

  /**
   * Tope del IVA sobre la comisión en una fecha: la tasa general publicada. Sin regla publicada,
   * vacío; quien llama cae al tope legal (D6).
   */
  public Optional<BigDecimal> generalVatRate(LocalDate date) {
    if (date == null) {
      return Optional.empty();
    }
    return rates.taxRule(MX, VAT, GENERAL, ANY, ANY, date).map(TaxRuleView::rate);
  }

  private Optional<String> planOf(String brokerCode, String requested) {
    List<PlanView> plans = rates.plans(brokerCode);
    if (requested != null && !requested.isBlank()) {
      return plans.stream()
          .map(PlanView::planCode)
          .filter(code -> code.equalsIgnoreCase(requested.trim()))
          .findFirst();
    }
    List<PlanView> eligible =
        plans.stream().filter(p -> !"US_RESIDENTS_ONLY".equals(p.eligibility())).toList();
    return eligible.size() == 1 ? Optional.of(eligible.get(0).planCode()) : Optional.empty();
  }

  private BigDecimal tierMetric(
      QuoteRequest request, String brokerCode, List<FeeRuleView> schedule) {
    return schedule.stream()
        .filter(line -> !"NONE".equals(line.tierBasis()))
        .findFirst()
        .flatMap(
            line ->
                tiers.metric(
                    request.userId(),
                    brokerCode,
                    line.tierBasis(),
                    line.tierUnit(),
                    request.tradeDate()))
        .orElse(null);
  }

  /**
   * Con la tasa del comprobante, la comisión no salió del tarifario: se sella la tasa pero no la
   * versión, y solo cuenta como uso la regla del IVA.
   */
  private static RateStamp stampOf(FeeQuote quote, boolean rateFromConfirmation, LocalDate date) {
    List<RateStamp.AppliedRule> rules =
        quote.appliedRules().stream()
            .filter(
                r -> !rateFromConfirmation || r.publicationId().equals(quote.taxPublicationId()))
            .map(r -> new RateStamp.AppliedRule(r.publicationId(), r.ruleKey()))
            .toList();
    return new RateStamp(
        quote.appliedCommissionRate(),
        quote.appliedVatRate(),
        rateFromConfirmation ? null : quote.feePublicationId(),
        quote.taxPublicationId(),
        rules,
        date);
  }
}
