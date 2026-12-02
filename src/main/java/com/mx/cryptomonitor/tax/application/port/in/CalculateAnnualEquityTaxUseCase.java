package com.mx.cryptomonitor.tax.application.port.in;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Calcula el reporte fiscal anual de acciones por régimen (ADR-0017 F1). API pública del módulo
 * {@code tax} (named interface port.in); devuelve DTOs planos, no el modelo de dominio.
 *
 * <p>Es estimación/verificación, no asesoría fiscal ni sustituto de la declaración: el reporte
 * lleva el {@code disclaimer} y debe cotejarse contra la constancia anual de GBM.
 */
public interface CalculateAnnualEquityTaxUseCase {

  AnnualEquityTaxReport calculate(UUID userId, int fiscalYear);

  /** Reporte anual: una línea por régimen presente en el año, todo en MXN. */
  record AnnualEquityTaxReport(int fiscalYear, List<RegimeTaxLine> regimes, String disclaimer) {}

  /**
   * Resultado de un régimen. {@code cedularRate}/{@code estimatedTax} son nulos cuando el régimen
   * aún no define tasa en esta fase (US_EQUITY: acreditamiento en F2).
   *
   * <p>Sello de la tasa (ADR-0047 D6): {@code rateSource} dice de dónde salió la tasa cedular
   * ({@code RATEBOOK}: regla publicada; {@code CONFIGURATION}: propiedades, mientras conviven) y,
   * si salió del tarifario, con qué versión.
   */
  record RegimeTaxLine(
      String regime,
      String currency,
      BigDecimal grossGain,
      BigDecimal grossLoss,
      BigDecimal netResult,
      BigDecimal taxableBase,
      BigDecimal lossCarryforward,
      BigDecimal cedularRate,
      BigDecimal estimatedTax,
      String custody,
      boolean requiresReview,
      String rateSource,
      UUID ratePublicationId,
      Integer rateVersion) {

    /** Compat: sin sello de la tasa (antes de ADR-0047 F2). */
    public RegimeTaxLine(
        String regime,
        String currency,
        BigDecimal grossGain,
        BigDecimal grossLoss,
        BigDecimal netResult,
        BigDecimal taxableBase,
        BigDecimal lossCarryforward,
        BigDecimal cedularRate,
        BigDecimal estimatedTax,
        String custody,
        boolean requiresReview) {
      this(
          regime,
          currency,
          grossGain,
          grossLoss,
          netResult,
          taxableBase,
          lossCarryforward,
          cedularRate,
          estimatedTax,
          custody,
          requiresReview,
          null,
          null,
          null);
    }

    /** Compat: sin custodia ni marca de revisión (antes de ADR-0040 F5). */
    public RegimeTaxLine(
        String regime,
        String currency,
        BigDecimal grossGain,
        BigDecimal grossLoss,
        BigDecimal netResult,
        BigDecimal taxableBase,
        BigDecimal lossCarryforward,
        BigDecimal cedularRate,
        BigDecimal estimatedTax) {
      this(
          regime,
          currency,
          grossGain,
          grossLoss,
          netResult,
          taxableBase,
          lossCarryforward,
          cedularRate,
          estimatedTax,
          null,
          cedularRate == null);
    }
  }
}
