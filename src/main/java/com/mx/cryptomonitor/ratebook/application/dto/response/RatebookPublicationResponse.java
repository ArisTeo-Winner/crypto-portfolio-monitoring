package com.mx.cryptomonitor.ratebook.application.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;

/**
 * Una versión del tarifario con su vista previa (ADR-0047 D3). Los montos y tasas se devuelven como
 * texto decimal, igual que se capturan.
 *
 * @param rowVersion versión para {@code ETag}/{@code If-Match}
 */
public record RatebookPublicationResponse(
    UUID id,
    RatebookKind kind,
    String scope,
    int version,
    String status,
    String sourceReference,
    String sourceUrl,
    LocalDate sourceCapturedAt,
    String evidenceSha256,
    String notes,
    String retroactiveReason,
    UUID createdBy,
    Instant createdAt,
    UUID publishedBy,
    Instant publishedAt,
    String closeReason,
    UUID supersedesId,
    long rowVersion,
    List<TaxRule> taxRules,
    List<FeeRule> feeRules,
    List<Plan> plans,
    Preview preview) {

  public record TaxRule(
      String ruleKey,
      String concept,
      String region,
      String counterparty,
      String condition,
      String rate,
      String basis,
      String period,
      LocalDate validFrom,
      LocalDate validTo,
      String legalReference) {}

  public record FeeRule(
      String ruleKey,
      String planCode,
      String market,
      String instrument,
      String component,
      String side,
      String liquidityRole,
      String tierBasis,
      String tierUnit,
      String tierLower,
      boolean tierLowerInclusive,
      String tierUpper,
      boolean tierUpperInclusive,
      String rate,
      String amount,
      String minPerOrder,
      String maxPctOfTrade,
      String currency,
      String rounding,
      boolean vatApplies,
      String vatBase,
      LocalDate validFrom,
      LocalDate validTo) {}

  public record Plan(String planCode, String displayName, String eligibility) {}

  /**
   * Comparación contra la versión vigente.
   *
   * @param againstVersion versión vigente con la que se comparó; null si no hay
   */
  public record Preview(
      Integer againstVersion,
      List<String> added,
      List<String> removed,
      Impact impact,
      List<String> warnings) {}

  /**
   * @param timesApplied cuántas veces se aplicaron las reglas cuyo pasado cambia (proyección
   *     {@code rate_usage})
   */
  public record Impact(
      boolean retroactive,
      List<String> changedStartedRules,
      long timesApplied,
      List<Integer> fiscalYearsAffected) {}

  public static String text(BigDecimal value) {
    return value == null ? null : value.stripTrailingZeros().toPlainString();
  }
}
