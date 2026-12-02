package com.mx.cryptomonitor.ratebook.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectura del tarifario vigente (ADR-0047 D6). Solo devuelve vistas inmutables con la versión de la
 * que salieron, para que el consumidor la selle junto al monto que calcule. Sin versión publicada
 * para el ámbito, responde vacío: el consumidor no inventa una tasa.
 */
public interface RateQueryPort {

  /**
   * Regla fiscal vigente en {@code date}. Busca primero la contraparte y la condición exactas y, si
   * no hay, la regla general ({@code ANY}).
   */
  Optional<TaxRuleView> taxRule(
      String jurisdiction,
      String concept,
      String region,
      String counterparty,
      String condition,
      LocalDate date);

  /**
   * Componentes vigentes en {@code date} para una operación. Cada componente puede traer varios
   * escalones; el consumidor elige el suyo con su propia métrica ({@code tierBasis}).
   */
  List<FeeRuleView> feeSchedule(
      String broker,
      String plan,
      String market,
      String instrument,
      String side,
      String liquidityRole,
      LocalDate date);

  /** Planes del broker en su versión vigente, con sus requisitos. */
  List<PlanView> plans(String broker);

  /** Código del broker para un nombre o alias (Bursanet → ACTINVER_TRADE). */
  Optional<String> resolveBroker(String nameOrAlias);

  record TaxRuleView(
      UUID publicationId,
      int version,
      String ruleKey,
      String concept,
      String region,
      String counterparty,
      String condition,
      BigDecimal rate,
      String basis,
      String period,
      LocalDate validFrom,
      LocalDate validTo,
      String legalReference) {}

  record FeeRuleView(
      UUID publicationId,
      int version,
      String ruleKey,
      String planCode,
      String market,
      String instrument,
      String component,
      String side,
      String liquidityRole,
      String tierBasis,
      String tierUnit,
      BigDecimal tierLower,
      boolean tierLowerInclusive,
      BigDecimal tierUpper,
      boolean tierUpperInclusive,
      BigDecimal rate,
      BigDecimal amount,
      BigDecimal minPerOrder,
      BigDecimal maxPctOfTrade,
      String currency,
      String rounding,
      boolean vatApplies,
      String vatBase,
      LocalDate validFrom,
      LocalDate validTo) {}

  record PlanView(String planCode, String displayName, String eligibility) {}
}
