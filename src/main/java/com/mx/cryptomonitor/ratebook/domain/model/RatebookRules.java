package com.mx.cryptomonitor.ratebook.domain.model;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookValidationException;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Basis;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Component;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Condition;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Eligibility;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Instrument;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.LiquidityRole;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Market;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Period;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Region;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Rounding;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Side;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.TaxConcept;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.TierBasis;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.TierUnit;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.VatBase;

/**
 * Reglas de un borrador del tarifario (ADR-0047 D4). Reúne todas las violaciones antes de fallar,
 * para que el administrador las corrija de una vez (422 con la lista).
 */
public final class RatebookRules {

  public static final Set<String> TAX_SCOPES = Set.of("MX", "US");
  private static final Pattern BROKER_SCOPE = Pattern.compile("^[A-Z][A-Z0-9_]{1,31}$");
  private static final Pattern PLAN_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,31}$");
  private static final Pattern COUNTRY = Pattern.compile("^[A-Z]{2}$");
  private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");
  private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");
  // Sin marcado ni escapes: lo capturado se muestra después en la pantalla de administración.
  private static final Pattern UNSAFE_TEXT = Pattern.compile("[<>{}\\\\\\p{Cntrl}]");

  private static final BigDecimal MAX_VAT = new BigDecimal("0.30");
  private static final BigDecimal MAX_TAX = new BigDecimal("0.50");
  private static final BigDecimal MAX_PCT_COMMISSION = new BigDecimal("0.05");
  private static final BigDecimal MAX_PER_SHARE = new BigDecimal("0.10");
  private static final BigDecimal MAX_FIXED = new BigDecimal("1000");
  private static final BigDecimal MAX_PCT_OF_TRADE = new BigDecimal("0.10");

  private static final int MAX_TAX_LINES = 200;
  private static final int MAX_FEE_LINES = 500;
  private static final int MAX_PLANS = 50;

  private RatebookRules() {}

  /**
   * @param sourceDomains dominios permitidos para {@code sourceUrl} en este ámbito
   * @param diff diferencias contra la vigente (para exigir motivo si el cambio es retroactivo)
   * @throws RatebookValidationException con todas las violaciones
   */
  public static void validate(
      RatebookKind kind,
      String scope,
      RatebookDraft draft,
      LocalDate today,
      Set<String> sourceDomains,
      RatebookDiff diff) {
    List<String> errors = new ArrayList<>();
    validateScope(kind, scope, errors);
    validateHeader(draft, today, sourceDomains, errors);
    if (kind == RatebookKind.TAX_RULES) {
      if (!draft.feeRules().isEmpty() || !draft.plans().isEmpty()) {
        errors.add("Un catálogo de reglas fiscales no lleva tarifas ni planes");
      }
      validateTaxRules(draft.taxRules(), errors);
    } else {
      if (!draft.taxRules().isEmpty()) {
        errors.add("Un catálogo de tarifas no lleva reglas fiscales");
      }
      validatePlans(draft.plans(), errors);
      validateFeeRules(draft.feeRules(), plansOf(draft.plans()), errors);
    }
    if (diff != null && diff.retroactive() && isBlank(draft.retroactiveReason())) {
      errors.add(
          "El cambio modifica periodos ya iniciados ("
              + String.join(", ", diff.changedStartedRuleKeys())
              + "): escribe el motivo en retroactiveReason");
    }
    if (!errors.isEmpty()) {
      throw new RatebookValidationException(errors);
    }
  }

  public static void validateReason(String reason) {
    List<String> errors = new ArrayList<>();
    text("reason", reason, 500, true, errors);
    if (!errors.isEmpty()) {
      throw new RatebookValidationException(errors);
    }
  }

  // ── Encabezado ──────────────────────────────────────────────────────────────

  private static void validateScope(RatebookKind kind, String scope, List<String> errors) {
    if (kind == RatebookKind.TAX_RULES && !TAX_SCOPES.contains(scope)) {
      errors.add("Jurisdicción no soportada: " + scope + " (MX o US)");
    }
    if (kind == RatebookKind.BROKER_FEES
        && (scope == null || !BROKER_SCOPE.matcher(scope).matches())) {
      errors.add("Código de broker inválido: mayúsculas, números y _ (2 a 32)");
    }
  }

  private static void validateHeader(
      RatebookDraft draft, LocalDate today, Set<String> sourceDomains, List<String> errors) {
    text("sourceReference", draft.sourceReference(), 300, true, errors);
    text("notes", draft.notes(), 500, false, errors);
    text("retroactiveReason", draft.retroactiveReason(), 500, false, errors);
    if (draft.sourceCapturedAt() == null) {
      errors.add("sourceCapturedAt es obligatoria");
    } else if (draft.sourceCapturedAt().isAfter(today)) {
      errors.add("sourceCapturedAt no puede ser futura");
    }
    if (draft.evidenceSha256() != null && !SHA256.matcher(draft.evidenceSha256()).matches()) {
      errors.add("evidenceSha256 debe ser SHA-256 en hexadecimal minúsculo (64 caracteres)");
    }
    validateSourceUrl(draft.sourceUrl(), sourceDomains, errors);
  }

  /**
   * Solo {@code https} y dominios oficiales del ámbito. La URL se guarda como referencia y nunca se
   * descarga, así que no abre una superficie de SSRF.
   */
  private static void validateSourceUrl(String raw, Set<String> domains, List<String> errors) {
    if (isBlank(raw) || raw.length() > 512) {
      errors.add("sourceUrl es obligatoria (máximo 512 caracteres)");
      return;
    }
    try {
      URI uri = URI.create(raw.trim());
      String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null) {
        errors.add("sourceUrl debe ser https, sin usuario ni contraseña");
        return;
      }
      boolean allowed = domains.stream().anyMatch(d -> host.equals(d) || host.endsWith("." + d));
      if (!allowed) {
        errors.add(
            "sourceUrl debe ser de un dominio oficial del ámbito: " + String.join(", ", domains));
      }
    } catch (IllegalArgumentException ex) {
      errors.add("sourceUrl no es una URL válida");
    }
  }

  // ── Reglas fiscales ─────────────────────────────────────────────────────────

  private static void validateTaxRules(List<TaxRuleLine> lines, List<String> errors) {
    if (lines.isEmpty() || lines.size() > MAX_TAX_LINES) {
      errors.add("Se esperan de 1 a " + MAX_TAX_LINES + " reglas fiscales");
      return;
    }
    for (int i = 0; i < lines.size(); i++) {
      TaxRuleLine l = lines.get(i);
      String at = "taxRules[" + i + "]";
      var concept = RatebookCodes.parse(TaxConcept.class, l.getConcept());
      enumField(at + ".concept", concept.isPresent(), l.getConcept(), errors);
      enumField(
          at + ".region",
          RatebookCodes.parse(Region.class, l.getRegion()).isPresent(),
          l.getRegion(),
          errors);
      enumField(
          at + ".condition",
          RatebookCodes.parse(Condition.class, l.getCondition()).isPresent(),
          l.getCondition(),
          errors);
      var basis = RatebookCodes.parse(Basis.class, l.getBasis());
      enumField(at + ".basis", basis.isPresent(), l.getBasis(), errors);
      var period = RatebookCodes.parse(Period.class, l.getPeriod());
      enumField(at + ".period", period.isPresent(), l.getPeriod(), errors);
      if (!"ANY".equals(l.getCounterparty())
          && (l.getCounterparty() == null || !COUNTRY.matcher(l.getCounterparty()).matches())) {
        errors.add(at + ".counterparty debe ser ANY o un código de país de 2 letras");
      }
      BigDecimal max =
          concept.filter(c -> c == TaxConcept.VAT_ON_BROKERAGE).isPresent() ? MAX_VAT : MAX_TAX;
      rate(at + ".rate", l.getRate(), max, 6, true, errors);
      validity(at, l.getValidFrom(), l.getValidTo(), errors);
      text(at + ".legalReference", l.getLegalReference(), 200, true, errors);
      if (concept.isPresent() && basis.isPresent() && period.isPresent()) {
        conceptCoherence(at, concept.get(), basis.get(), period.get(), errors);
      }
    }
    noOverlap(
        lines.stream()
            .collect(
                Collectors.groupingBy(
                    TaxRuleLine::ruleKey,
                    LinkedHashMap::new,
                    Collectors.mapping(
                        l -> new Window(l.getValidFrom(), l.getValidTo()), Collectors.toList()))),
        errors);
  }

  private static void conceptCoherence(
      String at, TaxConcept concept, Basis basis, Period period, List<String> errors) {
    switch (concept) {
      case ISR_CEDULAR_EQUITY -> {
        if (period != Period.ANNUAL || basis != Basis.ON_ANNUAL_NET_GAIN) {
          errors.add(
              at + ": el ISR cedular es anual sobre la ganancia neta (ANNUAL, ON_ANNUAL_NET_GAIN)");
        }
      }
      case VAT_ON_BROKERAGE -> {
        if (period != Period.PER_TRANSACTION || basis != Basis.ON_COMMISSION) {
          errors.add(at + ": el IVA de corretaje es por operación sobre la comisión");
        }
      }
      case DIVIDEND_WITHHOLDING_MX, DIVIDEND_WITHHOLDING_SOURCE -> {
        if (period != Period.PER_PAYMENT
            || (basis != Basis.ON_GROSS_DIVIDEND && basis != Basis.ON_NET_AFTER_FOREIGN)) {
          errors.add(at + ": una retención de dividendos es por pago, sobre el bruto o el neto");
        }
      }
    }
  }

  // ── Planes y tarifas ────────────────────────────────────────────────────────

  private static void validatePlans(List<PlanLine> plans, List<String> errors) {
    if (plans.isEmpty() || plans.size() > MAX_PLANS) {
      errors.add("Se esperan de 1 a " + MAX_PLANS + " planes");
      return;
    }
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < plans.size(); i++) {
      PlanLine p = plans.get(i);
      String at = "plans[" + i + "]";
      if (p.getPlanCode() == null || !PLAN_CODE.matcher(p.getPlanCode()).matches()) {
        errors.add(at + ".planCode inválido: mayúsculas, números y _ (2 a 32)");
      } else if (!seen.add(p.getPlanCode())) {
        errors.add(at + ".planCode repetido: " + p.getPlanCode());
      }
      text(at + ".displayName", p.getDisplayName(), 80, true, errors);
      enumField(
          at + ".eligibility",
          RatebookCodes.parse(Eligibility.class, p.getEligibility()).isPresent(),
          p.getEligibility(),
          errors);
    }
  }

  private static Set<String> plansOf(List<PlanLine> plans) {
    return plans.stream()
        .map(PlanLine::getPlanCode)
        .filter(Objects::nonNull)
        .collect(Collectors.toSet());
  }

  private static void validateFeeRules(
      List<FeeRuleLine> lines, Set<String> plans, List<String> errors) {
    if (lines.isEmpty() || lines.size() > MAX_FEE_LINES) {
      errors.add("Se esperan de 1 a " + MAX_FEE_LINES + " componentes de tarifa");
      return;
    }
    for (int i = 0; i < lines.size(); i++) {
      validateFeeLine("feeRules[" + i + "]", lines.get(i), plans, errors);
    }
    // Escalones completos por componente y vigencia; vigencias de un componente sin traslapes.
    Map<String, List<FeeRuleLine>> byComponentAndWindow =
        lines.stream()
            .collect(
                Collectors.groupingBy(
                    l -> l.componentKey() + "@" + l.getValidFrom() + ".." + l.getValidTo(),
                    LinkedHashMap::new,
                    Collectors.toList()));
    byComponentAndWindow.forEach((key, group) -> tiersComplete(key, group, errors));

    Map<String, List<Window>> windowsByComponent = new LinkedHashMap<>();
    byComponentAndWindow.values().stream()
        .map(group -> group.get(0))
        .forEach(
            l ->
                windowsByComponent
                    .computeIfAbsent(l.componentKey(), k -> new ArrayList<>())
                    .add(new Window(l.getValidFrom(), l.getValidTo())));
    noOverlap(windowsByComponent, errors);
  }

  private static void validateFeeLine(
      String at, FeeRuleLine l, Set<String> plans, List<String> errors) {
    if (!plans.contains(l.getPlanCode())) {
      errors.add(at + ".planCode no está en la lista de planes: " + l.getPlanCode());
    }
    var market = RatebookCodes.parse(Market.class, l.getMarket());
    enumField(at + ".market", market.isPresent(), l.getMarket(), errors);
    enumField(
        at + ".instrument",
        RatebookCodes.parse(Instrument.class, l.getInstrument()).isPresent(),
        l.getInstrument(),
        errors);
    var component = RatebookCodes.parse(Component.class, l.getComponent());
    enumField(at + ".component", component.isPresent(), l.getComponent(), errors);
    enumField(
        at + ".side",
        RatebookCodes.parse(Side.class, l.getSide()).isPresent(),
        l.getSide(),
        errors);
    enumField(
        at + ".liquidityRole",
        RatebookCodes.parse(LiquidityRole.class, l.getLiquidityRole()).isPresent(),
        l.getLiquidityRole(),
        errors);
    enumField(
        at + ".rounding",
        RatebookCodes.parse(Rounding.class, l.getRounding()).isPresent(),
        l.getRounding(),
        errors);
    var tierBasis = RatebookCodes.parse(TierBasis.class, l.getTierBasis());
    enumField(at + ".tierBasis", tierBasis.isPresent(), l.getTierBasis(), errors);
    if (l.getCurrency() == null || !CURRENCY.matcher(l.getCurrency()).matches()) {
      errors.add(at + ".currency debe ser un código ISO de 3 letras");
    }
    component.ifPresent(c -> componentAmounts(at, c, l, errors));
    amount(at + ".minPerOrder", l.getMinPerOrder(), MAX_FIXED, errors);
    rate(at + ".maxPctOfTrade", l.getMaxPctOfTrade(), MAX_PCT_OF_TRADE, 6, false, errors);
    validity(at, l.getValidFrom(), l.getValidTo(), errors);
    // El IVA mexicano grava el servicio prestado en México.
    if (l.isVatApplies()) {
      if (market.isPresent() && market.get() != Market.MX_BMV && market.get() != Market.MX_SIC) {
        errors.add(at + ": el IVA mexicano solo aplica en MX_BMV o MX_SIC");
      }
      enumField(
          at + ".vatBase",
          RatebookCodes.parse(VatBase.class, l.getVatBase()).isPresent(),
          l.getVatBase(),
          errors);
    } else if (l.getVatBase() != null) {
      errors.add(at + ".vatBase solo va cuando vatApplies es true");
    }
    tierBasis.ifPresent(b -> tierFields(at, b, l, errors));
  }

  private static void componentAmounts(String at, Component c, FeeRuleLine l, List<String> errors) {
    switch (c) {
      case COMMISSION_PCT -> {
        rate(at + ".rate", l.getRate(), MAX_PCT_COMMISSION, 8, true, errors);
        mustBeNull(at + ".amount", l.getAmount(), errors);
      }
      case COMMISSION_PER_SHARE -> {
        rate(at + ".rate", l.getRate(), MAX_PER_SHARE, 8, true, errors);
        mustBeNull(at + ".amount", l.getAmount(), errors);
      }
      case COMMISSION_PER_ORDER -> {
        amount(at + ".amount", l.getAmount(), MAX_FIXED, errors);
        if (l.getAmount() == null) {
          errors.add(at + ".amount es obligatorio en COMMISSION_PER_ORDER");
        }
        mustBeNull(at + ".rate", l.getRate(), errors);
      }
      case REGULATORY_SEC, REGULATORY_FINRA_TAF -> {
        if (l.getRate() == null && l.getAmount() == null) {
          errors.add(at + ": un cargo regulatorio lleva rate o amount");
        }
        rate(at + ".rate", l.getRate(), MAX_PCT_COMMISSION, 8, false, errors);
        amount(at + ".amount", l.getAmount(), MAX_FIXED, errors);
      }
      case PASS_THROUGH -> {
        // Cargos de terceros que no se pueden predecir: el monto sale del comprobante.
        mustBeNull(at + ".rate", l.getRate(), errors);
        mustBeNull(at + ".amount", l.getAmount(), errors);
      }
    }
  }

  private static void tierFields(String at, TierBasis basis, FeeRuleLine l, List<String> errors) {
    if (basis == TierBasis.NONE) {
      if (l.getTierUnit() != null || l.getTierLower() != null || l.getTierUpper() != null) {
        errors.add(at + ": sin escalón (NONE) no lleva tierUnit ni límites");
      }
      return;
    }
    var unit = RatebookCodes.parse(TierUnit.class, l.getTierUnit());
    if (unit.isEmpty()) {
      errors.add(at + ".tierUnit es obligatorio con escalones (MXN, USD o SHARES)");
    } else if ((basis == TierBasis.SHARES_MONTH) != (unit.get() == TierUnit.SHARES)) {
      errors.add(at + ".tierUnit no corresponde a " + basis);
    }
    if (l.getTierLower() != null && l.getTierLower().signum() < 0) {
      errors.add(at + ".tierLower no puede ser negativo");
    }
    if (l.getTierLower() != null
        && l.getTierUpper() != null
        && l.getTierUpper().compareTo(l.getTierLower()) <= 0) {
      errors.add(at + ": tierUpper debe ser mayor que tierLower");
    }
  }

  /**
   * Los escalones de un componente en una vigencia cubren de 0 a infinito sin huecos ni traslapes:
   * en cada frontera, exactamente uno de los dos lados incluye el límite.
   */
  private static void tiersComplete(String key, List<FeeRuleLine> group, List<String> errors) {
    if ("NONE".equals(group.get(0).getTierBasis())) {
      if (group.size() > 1) {
        errors.add(key + ": un componente sin escalones no puede repetirse");
      }
      return;
    }
    List<FeeRuleLine> sorted =
        group.stream()
            .sorted(
                Comparator.comparing(
                    l -> l.getTierLower() == null ? BigDecimal.ZERO : l.getTierLower()))
            .toList();
    FeeRuleLine first = sorted.get(0);
    if (first.getTierLower() != null
        && (first.getTierLower().signum() != 0 || !first.isTierLowerInclusive())) {
      errors.add(key + ": el primer escalón debe empezar en 0 (incluido)");
    }
    for (int i = 1; i < sorted.size(); i++) {
      FeeRuleLine prev = sorted.get(i - 1);
      FeeRuleLine next = sorted.get(i);
      if (prev.getTierUpper() == null) {
        errors.add(key + ": un escalón sin límite superior debe ser el último");
        return;
      }
      if (next.getTierLower() == null || prev.getTierUpper().compareTo(next.getTierLower()) != 0) {
        errors.add(
            key + ": hueco o traslape entre " + prev.getTierUpper() + " y " + next.getTierLower());
      } else if (prev.isTierUpperInclusive() == next.isTierLowerInclusive()) {
        errors.add(
            key
                + ": en "
                + prev.getTierUpper()
                + " exactamente uno de los dos escalones debe incluir el límite");
      }
    }
    if (sorted.get(sorted.size() - 1).getTierUpper() != null) {
      errors.add(key + ": el último escalón no debe tener límite superior");
    }
  }

  // ── Utilidades ──────────────────────────────────────────────────────────────

  private record Window(LocalDate from, LocalDate to) {
    boolean overlaps(Window other) {
      boolean thisEndsBefore = to != null && !to.isAfter(other.from);
      boolean otherEndsBefore = other.to != null && !other.to.isAfter(from);
      return !thisEndsBefore && !otherEndsBefore;
    }
  }

  private static void noOverlap(Map<String, List<Window>> windowsByKey, List<String> errors) {
    windowsByKey.forEach(
        (key, windows) -> {
          for (int i = 0; i < windows.size(); i++) {
            for (int j = i + 1; j < windows.size(); j++) {
              Window a = windows.get(i);
              Window b = windows.get(j);
              if (a.from != null && b.from != null && a.overlaps(b)) {
                errors.add(key + ": vigencias traslapadas (" + a.from + " y " + b.from + ")");
              }
            }
          }
        });
  }

  private static void validity(String at, LocalDate from, LocalDate to, List<String> errors) {
    if (from == null) {
      errors.add(at + ".validFrom es obligatoria");
    } else if (to != null && !to.isAfter(from)) {
      errors.add(at + ": validTo debe ser posterior a validFrom");
    }
  }

  private static void rate(
      String field,
      BigDecimal value,
      BigDecimal max,
      int maxScale,
      boolean required,
      List<String> errors) {
    if (value == null) {
      if (required) {
        errors.add(field + " es obligatoria");
      }
      return;
    }
    if (value.signum() < 0 || value.compareTo(max) > 0) {
      errors.add(
          field
              + " fuera de rango: de 0 a "
              + max.toPlainString()
              + " (como fracción: 0.16 = 16 %)");
    }
    if (value.stripTrailingZeros().scale() > maxScale) {
      errors.add(field + " admite hasta " + maxScale + " decimales");
    }
  }

  private static void amount(String field, BigDecimal value, BigDecimal max, List<String> errors) {
    if (value == null) {
      return;
    }
    if (value.signum() < 0 || value.compareTo(max) > 0) {
      errors.add(field + " fuera de rango: de 0 a " + max.toPlainString());
    }
    if (value.stripTrailingZeros().scale() > 4) {
      errors.add(field + " admite hasta 4 decimales");
    }
  }

  private static void mustBeNull(String field, Object value, List<String> errors) {
    if (value != null) {
      errors.add(field + " no aplica a este componente");
    }
  }

  private static void enumField(String field, boolean valid, String raw, List<String> errors) {
    if (!valid) {
      errors.add(field + " inválido: " + raw);
    }
  }

  private static void text(
      String field, String value, int max, boolean required, List<String> errors) {
    if (isBlank(value)) {
      if (required) {
        errors.add(field + " es obligatorio");
      }
      return;
    }
    if (value.length() > max) {
      errors.add(field + " admite hasta " + max + " caracteres");
    }
    if (UNSAFE_TEXT.matcher(value).find()) {
      errors.add(field + " contiene caracteres no permitidos (< > { } \\ o de control)");
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
