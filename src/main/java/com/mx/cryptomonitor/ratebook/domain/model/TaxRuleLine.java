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

/** Una regla fiscal con su vigencia (ADR-0047 D1). Inmutable una vez publicada. */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class TaxRuleLine {

  @Column(name = "concept", nullable = false, length = 40)
  private String concept;

  @Column(name = "region", nullable = false, length = 24)
  private String region;

  @Column(name = "counterparty", nullable = false, length = 8)
  private String counterparty;

  @Column(name = "condition", nullable = false, length = 24)
  private String condition;

  @Column(name = "rate", nullable = false, precision = 9, scale = 6)
  private BigDecimal rate;

  @Column(name = "basis", nullable = false, length = 24)
  private String basis;

  @Column(name = "period", nullable = false, length = 16)
  private String period;

  @Column(name = "valid_from", nullable = false)
  private LocalDate validFrom;

  @Column(name = "valid_to")
  private LocalDate validTo;

  @Column(name = "legal_reference", nullable = false, length = 200)
  private String legalReference;

  /** Llave estable de la regla, sin la vigencia: identifica "la misma regla" entre versiones. */
  public String ruleKey() {
    return "TAX:" + concept + ":" + region + ":" + counterparty + ":" + condition;
  }

  /** Llave con vigencia y tasa: dos líneas con la misma firma son la misma regla publicada. */
  public String signature() {
    return ruleKey()
        + "@"
        + validFrom
        + ".."
        + validTo
        + "="
        + rate.stripTrailingZeros().toPlainString()
        + ":"
        + basis
        + ":"
        + period;
  }
}
