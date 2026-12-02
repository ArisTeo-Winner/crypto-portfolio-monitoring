package com.mx.cryptomonitor.transaction.application.dto.response;

import java.math.BigDecimal;

import com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus;

/**
 * Desglose de friccion de corretaje para auditoria del usuario en la UI. Los campos
 * gross/total/net/ adjusted son derivados y siempre estan presentes;
 * comision/IVA/otherFees/reviewStatus solo cuando la transaccion se importo con desglose de broker
 * (NULL en altas manuales).
 */
public record FrictionBreakdownView(
    BigDecimal grossAmount,
    BigDecimal brokerCommission,
    BigDecimal brokerIva,
    BigDecimal otherFees,
    BigDecimal totalFrictionCost,
    BigDecimal finalNetCost,
    BigDecimal adjustedUnitPrice,
    BigDecimal perUnitFriction,
    ReviewStatus reviewStatus,
    // ADR-0005 rev. 2026-11-29: motivo de la revisión (IVA_OUTSIDE_MX); null si no hay uno propio.
    String reviewReason) {

  /** Compat: sin motivo de revisión. */
  public FrictionBreakdownView(
      BigDecimal grossAmount,
      BigDecimal brokerCommission,
      BigDecimal brokerIva,
      BigDecimal otherFees,
      BigDecimal totalFrictionCost,
      BigDecimal finalNetCost,
      BigDecimal adjustedUnitPrice,
      BigDecimal perUnitFriction,
      ReviewStatus reviewStatus) {
    this(
        grossAmount,
        brokerCommission,
        brokerIva,
        otherFees,
        totalFrictionCost,
        finalNetCost,
        adjustedUnitPrice,
        perUnitFriction,
        reviewStatus,
        null);
  }
}
