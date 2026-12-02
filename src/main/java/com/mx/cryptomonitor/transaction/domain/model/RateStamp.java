package com.mx.cryptomonitor.transaction.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Con qué tasas calculó el sistema la fricción de una operación (ADR-0047 D6, R7). Se guarda junto
 * a los montos: si después se publica otra tasa, la operación sigue diciendo con cuál se calculó.
 *
 * @param commissionRate tasa de comisión usada (del tarifario o del comprobante)
 * @param vatRate tasa del IVA usada; null si la operación no lleva IVA
 * @param feePublicationId versión del tarifario del broker; null si la tasa vino del comprobante
 * @param taxPublicationId versión de las reglas fiscales del IVA
 * @param rules reglas del tarifario usadas, para avisar a {@code ratebook} de su uso
 * @param appliedOn fecha de la operación: la que decide qué tasa estaba vigente
 */
public record RateStamp(
    BigDecimal commissionRate,
    BigDecimal vatRate,
    UUID feePublicationId,
    UUID taxPublicationId,
    List<AppliedRule> rules,
    LocalDate appliedOn) {

  public RateStamp {
    rules = rules == null ? List.of() : List.copyOf(rules);
  }

  /** Una regla publicada que se usó: versión y llave estable. */
  public record AppliedRule(UUID publicationId, String ruleKey) {}
}
