package com.mx.cryptomonitor.ratebook.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Un plan del broker con sus requisitos (ADR-0047 D1): IBKR Lite es solo para residentes de EUA.
 */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class PlanLine {

  @Column(name = "plan_code", nullable = false, length = 32)
  private String planCode;

  @Column(name = "display_name", nullable = false, length = 80)
  private String displayName;

  @Column(name = "eligibility", nullable = false, length = 32)
  private String eligibility;
}
