package com.mx.cryptomonitor.ratebook.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.mx.cryptomonitor.ratebook.api.RateQueryPort.FeeRuleView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;

/**
 * Calcula comisión e IVA de una operación con la tarifa publicada (ADR-0047 D6). Función pura, sin
 * E/S: el consumidor le pasa la tarifa vigente ({@link RateQueryPort#feeSchedule}), su propia
 * métrica de escalón y la regla del IVA. {@code ratebook} nunca ve datos del usuario.
 *
 * <p>Por componente: elige el escalón, aplica tasa o monto, mínimo y máximo por orden y redondea
 * según la regla publicada. El IVA se calcula sobre la suma de las bases ({@code RAW}: la comisión
 * sin redondear, como GBM; {@code ROUNDED}: la comisión ya redondeada) y se redondea a centavos.
 *
 * <p>Nunca inventa un monto: un cargo de terceros ({@code PASS_THROUGH}), un IVA sin regla
 * publicada o un escalón que no cubre la métrica quedan como aviso y el resultado no es completo.
 */
public final class FeeScheduleEvaluator {

  public static final String TIER_METRIC_UNKNOWN = "TIER_METRIC_UNKNOWN";
  public static final String TIER_NOT_FOUND = "TIER_NOT_FOUND";
  public static final String PASS_THROUGH_NOT_ESTIMATED = "PASS_THROUGH_NOT_ESTIMATED";
  public static final String VAT_RULE_MISSING = "VAT_RULE_MISSING";
  public static final String RATE_OVERRIDDEN = "RATE_OVERRIDDEN";

  private static final int MONEY_SCALE = 2;

  private FeeScheduleEvaluator() {}

  /**
   * @param schedule componentes vigentes de un broker, plan, mercado y lado (no vacío)
   * @param tierMetric métrica de escalón del usuario en la unidad de la tarifa; null = desconocida
   *     (se usa el primer escalón, el de tasa más alta en las tarifas revisadas)
   * @param order cantidad y precio de la operación
   * @param vatRule regla vigente del IVA; null si no hay publicada
   * @param commissionRateOverride tasa que manda sobre el escalón: la impresa en el comprobante o
   *     la corrección del usuario (D2); null = la del escalón
   */
  public static FeeQuote evaluate(
      List<FeeRuleView> schedule,
      BigDecimal tierMetric,
      Order order,
      TaxRuleView vatRule,
      BigDecimal commissionRateOverride) {
    if (schedule == null || schedule.isEmpty()) {
      throw new IllegalArgumentException("Sin tarifa publicada no hay nada que evaluar");
    }
    Objects.requireNonNull(order, "order");
    BigDecimal quantity = nz(order.quantity());
    BigDecimal gross = quantity.multiply(nz(order.unitPrice()));

    Set<String> warnings = new LinkedHashSet<>();
    List<AppliedRule> applied = new ArrayList<>();
    BigDecimal commissionRaw = BigDecimal.ZERO;
    BigDecimal commission = BigDecimal.ZERO;
    BigDecimal regulatory = BigDecimal.ZERO;
    BigDecimal vatBase = BigDecimal.ZERO;
    boolean vatNeeded = false;
    BigDecimal appliedRate = null;
    int ratedComponents = 0;
    boolean overrideUsed = false;

    for (List<FeeRuleView> component : byComponent(schedule).values()) {
      FeeRuleView line = pickTier(component, tierMetric, commissionRateOverride != null, warnings);
      if (line == null) {
        continue;
      }
      String kind = line.component();
      if ("PASS_THROUGH".equals(kind)) {
        warnings.add(PASS_THROUGH_NOT_ESTIMATED);
        continue;
      }
      applied.add(new AppliedRule(line.publicationId(), line.ruleKey()));
      BigDecimal raw;
      switch (kind) {
        case "COMMISSION_PCT", "COMMISSION_PER_SHARE" -> {
          BigDecimal rate = nz(line.rate());
          if (commissionRateOverride != null && !overrideUsed) {
            rate = commissionRateOverride;
            overrideUsed = true;
            warnings.add(RATE_OVERRIDDEN);
          }
          raw = ("COMMISSION_PCT".equals(kind) ? gross : quantity).multiply(rate);
          raw = applyMinMax(raw, gross, line);
          appliedRate = rate;
          ratedComponents++;
        }
        case "COMMISSION_PER_ORDER" -> raw = applyMinMax(nz(line.amount()), gross, line);
        default -> {
          // Cargos regulatorios: van aparte de la comisión y no llevan IVA.
          BigDecimal fee = line.rate() != null ? gross.multiply(line.rate()) : nz(line.amount());
          regulatory = regulatory.add(round(fee, line.rounding()));
          continue;
        }
      }
      BigDecimal rounded = round(raw, line.rounding());
      commissionRaw = commissionRaw.add(raw);
      commission = commission.add(rounded);
      if (line.vatApplies()) {
        vatNeeded = true;
        vatBase = vatBase.add("ROUNDED".equals(line.vatBase()) ? rounded : raw);
      }
    }

    BigDecimal vat = BigDecimal.ZERO.setScale(MONEY_SCALE);
    BigDecimal vatRate = null;
    UUID taxPublicationId = null;
    if (vatNeeded) {
      if (vatRule == null) {
        warnings.add(VAT_RULE_MISSING);
        vat = null;
      } else {
        vatRate = vatRule.rate();
        vat = vatBase.multiply(vatRate).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        taxPublicationId = vatRule.publicationId();
        applied.add(new AppliedRule(vatRule.publicationId(), vatRule.ruleKey()));
      }
    }
    FeeRuleView first = schedule.get(0);
    return new FeeQuote(
        gross.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
        commissionRaw,
        commission.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
        vat,
        regulatory.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
        ratedComponents == 1 ? appliedRate : null,
        vatRate,
        first.publicationId(),
        first.version(),
        taxPublicationId,
        first.currency(),
        List.copyOf(applied),
        List.copyOf(warnings));
  }

  private static Map<String, List<FeeRuleView>> byComponent(List<FeeRuleView> schedule) {
    Map<String, List<FeeRuleView>> groups = new LinkedHashMap<>();
    for (FeeRuleView line : schedule) {
      String key =
          line.planCode()
              + ":"
              + line.market()
              + ":"
              + line.instrument()
              + ":"
              + line.component()
              + ":"
              + line.side()
              + ":"
              + line.liquidityRole();
      groups.computeIfAbsent(key, k -> new ArrayList<>()).add(line);
    }
    return groups;
  }

  private static FeeRuleView pickTier(
      List<FeeRuleView> component,
      BigDecimal tierMetric,
      boolean rateOverridden,
      Set<String> warnings) {
    if (component.size() == 1 && "NONE".equals(component.get(0).tierBasis())) {
      return component.get(0);
    }
    BigDecimal metric = tierMetric;
    if (metric == null) {
      // Con la tasa del comprobante, el escalón solo aporta mínimo, máximo y redondeo.
      if (!rateOverridden) {
        warnings.add(TIER_METRIC_UNKNOWN);
      }
      metric = BigDecimal.ZERO;
    }
    for (FeeRuleView line : component) {
      if (contains(line, metric)) {
        return line;
      }
    }
    warnings.add(TIER_NOT_FOUND);
    return null;
  }

  private static boolean contains(FeeRuleView line, BigDecimal metric) {
    boolean lowerOk =
        line.tierLower() == null
            || (line.tierLowerInclusive()
                ? metric.compareTo(line.tierLower()) >= 0
                : metric.compareTo(line.tierLower()) > 0);
    boolean upperOk =
        line.tierUpper() == null
            || (line.tierUpperInclusive()
                ? metric.compareTo(line.tierUpper()) <= 0
                : metric.compareTo(line.tierUpper()) < 0);
    return lowerOk && upperOk;
  }

  /** Mínimo por orden y tope como porcentaje del monto operado; el tope gana (regla de IBKR). */
  private static BigDecimal applyMinMax(BigDecimal raw, BigDecimal gross, FeeRuleView line) {
    BigDecimal result = raw;
    if (line.minPerOrder() != null && result.compareTo(line.minPerOrder()) < 0) {
      result = line.minPerOrder();
    }
    if (line.maxPctOfTrade() != null) {
      BigDecimal cap = gross.multiply(line.maxPctOfTrade());
      if (result.compareTo(cap) > 0) {
        result = cap;
      }
    }
    return result;
  }

  private static BigDecimal round(BigDecimal value, String rounding) {
    RoundingMode mode = "TRUNCATE_2".equals(rounding) ? RoundingMode.DOWN : RoundingMode.HALF_UP;
    return value.setScale(MONEY_SCALE, mode);
  }

  private static BigDecimal nz(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }

  /** Lo mínimo de la operación que necesita la tarifa. */
  public record Order(BigDecimal quantity, BigDecimal unitPrice) {}

  /**
   * Una regla del tarifario que se usó: el consumidor la sella y publica {@code RateAppliedEvent}.
   */
  public record AppliedRule(UUID publicationId, String ruleKey) {}

  /**
   * Resultado de la evaluación, en la moneda de la tarifa.
   *
   * @param commissionRaw comisión sin redondear (base del IVA {@code RAW})
   * @param vat IVA a centavos; null si la tarifa lo exige y no hay regla publicada
   * @param appliedCommissionRate tasa de comisión usada cuando hay un solo componente con tasa
   * @param warnings avisos ({@link #TIER_METRIC_UNKNOWN}, {@link #VAT_RULE_MISSING}, ...)
   */
  public record FeeQuote(
      BigDecimal grossAmount,
      BigDecimal commissionRaw,
      BigDecimal commission,
      BigDecimal vat,
      BigDecimal regulatoryFees,
      BigDecimal appliedCommissionRate,
      BigDecimal appliedVatRate,
      UUID feePublicationId,
      int feeVersion,
      UUID taxPublicationId,
      String currency,
      List<AppliedRule> appliedRules,
      List<String> warnings) {

    /** Sin avisos que dejen fuera un monto: el cálculo cubre todo lo que cobra el broker. */
    public boolean complete() {
      return vat != null
          && !warnings.contains(PASS_THROUGH_NOT_ESTIMATED)
          && !warnings.contains(TIER_NOT_FOUND);
    }
  }
}
