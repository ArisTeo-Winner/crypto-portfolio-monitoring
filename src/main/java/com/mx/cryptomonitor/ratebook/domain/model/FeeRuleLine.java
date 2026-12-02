package com.mx.cryptomonitor.ratebook.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Un componente de la tarifa de un broker, con su escalón y vigencia (ADR-0047 D1). Inmutable una
 * vez publicado.
 */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class FeeRuleLine {

  @Column(name = "plan_code", nullable = false, length = 32)
  private String planCode;

  @Column(name = "market", nullable = false, length = 16)
  private String market;

  @Column(name = "instrument", nullable = false, length = 16)
  private String instrument;

  @Column(name = "component", nullable = false, length = 32)
  private String component;

  @Column(name = "side", nullable = false, length = 8)
  private String side;

  @Column(name = "liquidity_role", nullable = false, length = 8)
  private String liquidityRole;

  @Column(name = "tier_basis", nullable = false, length = 32)
  private String tierBasis;

  @Column(name = "tier_unit", length = 8)
  private String tierUnit;

  @Column(name = "tier_lower", precision = 19, scale = 2)
  private BigDecimal tierLower;

  @Column(name = "tier_lower_inclusive", nullable = false)
  private boolean tierLowerInclusive;

  @Column(name = "tier_upper", precision = 19, scale = 2)
  private BigDecimal tierUpper;

  @Column(name = "tier_upper_inclusive", nullable = false)
  private boolean tierUpperInclusive;

  @Column(name = "rate", precision = 12, scale = 8)
  private BigDecimal rate;

  @Column(name = "amount", precision = 19, scale = 4)
  private BigDecimal amount;

  @Column(name = "min_per_order", precision = 19, scale = 4)
  private BigDecimal minPerOrder;

  @Column(name = "max_pct_of_trade", precision = 9, scale = 6)
  private BigDecimal maxPctOfTrade;

  @Column(name = "currency", nullable = false, length = 3)
  private String currency;

  @Column(name = "rounding", nullable = false, length = 16)
  private String rounding;

  @Column(name = "vat_applies", nullable = false)
  private boolean vatApplies;

  @Column(name = "vat_base", length = 16)
  private String vatBase;

  @Column(name = "valid_from", nullable = false)
  private LocalDate validFrom;

  @Column(name = "valid_to")
  private LocalDate validTo;

  /** Llave del componente sin escalón ni vigencia: agrupa los escalones de una misma tarifa. */
  public String componentKey() {
    return "FEE:"
        + planCode
        + ":"
        + market
        + ":"
        + instrument
        + ":"
        + component
        + ":"
        + side
        + ":"
        + liquidityRole
        + ":"
        + tierBasis;
  }

  /** Llave estable de la regla: componente + escalón, sin vigencia. */
  public String ruleKey() {
    return componentKey() + ":" + bound(tierLower) + ".." + bound(tierUpper);
  }

  public String signature() {
    return ruleKey()
        + "@"
        + validFrom
        + ".."
        + validTo
        + "="
        + bound(rate)
        + "/"
        + bound(amount)
        + "/"
        + bound(minPerOrder)
        + "/"
        + bound(maxPctOfTrade)
        + ":"
        + tierLowerInclusive
        + tierUpperInclusive
        + ":"
        + currency
        + ":"
        + rounding
        + ":"
        + vatApplies
        + ":"
        + vatBase;
  }

  private static String bound(BigDecimal value) {
    return value == null ? "-" : value.stripTrailingZeros().toPlainString();
  }
}
