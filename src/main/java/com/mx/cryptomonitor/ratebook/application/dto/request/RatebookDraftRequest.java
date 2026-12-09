package com.mx.cryptomonitor.ratebook.application.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.mx.cryptomonitor.ratebook.domain.exception.RatebookBadRequestException;
import com.mx.cryptomonitor.ratebook.domain.model.FeeRuleLine;
import com.mx.cryptomonitor.ratebook.domain.model.PlanLine;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookDraft;
import com.mx.cryptomonitor.ratebook.domain.model.TaxRuleLine;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Borrador del tarifario (ADR-0047 D3). Las tasas y montos van como <b>texto decimal</b> ({@code
 * "0.0025"}), nunca como número flotante: el controlador rechaza números en esos campos y cualquier
 * campo desconocido (400). Las reglas de negocio (rangos, escalones, vigencias) se validan en el
 * dominio y responden 422.
 *
 * <p>Sin líneas, el borrador copia las de la versión vigente: sirve para corregir solo la fuente o
 * para empezar una edición.
 */
public record RatebookDraftRequest(
    @Schema(example = "GBM: ¿Qué comisiones cobran al invertir en GBM? (FAQ)") @Size(max = 300)
        String sourceReference,
    @Schema(example = "https://gbm.com/faqs/que-comisiones-cobran-al-invertir-en-gbm")
        @Size(max = 512)
        String sourceUrl,
    @Schema(example = "2026-11-29") LocalDate sourceCapturedAt,
    @Schema(description = "SHA-256 opcional del PDF o captura guardada aparte")
        String evidenceSha256,
    @Size(max = 500) String notes,
    @Schema(description = "Obligatorio si el cambio altera periodos ya iniciados") @Size(max = 500)
        String retroactiveReason,
    @Size(max = 200) List<@Valid @NotNull TaxRule> taxRules,
    @Size(max = 500) List<@Valid @NotNull FeeRule> feeRules,
    @Size(max = 50) List<@Valid @NotNull Plan> plans) {

  private static final Pattern DECIMAL = Pattern.compile("^\\d{1,12}(\\.\\d{1,8})?$");

  public record TaxRule(
      @Schema(example = "VAT_ON_BROKERAGE") String concept,
      @Schema(example = "GENERAL") String region,
      @Schema(example = "ANY") String counterparty,
      @Schema(example = "ANY") String condition,
      @Schema(example = "0.16", description = "Fracción como texto: 0.16 = 16 %") String rate,
      @Schema(example = "ON_COMMISSION") String basis,
      @Schema(example = "PER_TRANSACTION") String period,
      @Schema(example = "2010-01-01") LocalDate validFrom,
      LocalDate validTo,
      @Schema(example = "LIVA art. 1") String legalReference) {}

  public record FeeRule(
      @Schema(example = "STANDARD") String planCode,
      @Schema(example = "MX_BMV") String market,
      @Schema(example = "ANY") String instrument,
      @Schema(example = "COMMISSION_PCT") String component,
      @Schema(example = "ANY") String side,
      @Schema(example = "ANY") String liquidityRole,
      @Schema(example = "AVG_TRADED_3M") String tierBasis,
      @Schema(example = "MXN") String tierUnit,
      @Schema(example = "0") String tierLower,
      Boolean tierLowerInclusive,
      @Schema(example = "1000000") String tierUpper,
      Boolean tierUpperInclusive,
      @Schema(example = "0.0025") String rate,
      String amount,
      String minPerOrder,
      String maxPctOfTrade,
      @Schema(example = "MXN") String currency,
      @Schema(example = "TRUNCATE_2") String rounding,
      Boolean vatApplies,
      @Schema(example = "RAW") String vatBase,
      @Schema(example = "2026-11-29") LocalDate validFrom,
      LocalDate validTo) {}

  public record Plan(
      @Schema(example = "STANDARD") String planCode,
      @Schema(example = "GBM Trading MX") String displayName,
      @Schema(example = "MX_RESIDENTS_ONLY") String eligibility) {}

  /**
   * @throws RatebookBadRequestException si un decimal no tiene forma de número exacto
   */
  public RatebookDraft toDraft() {
    List<String> errors = new ArrayList<>();
    List<TaxRuleLine> tax =
        mapIndexed(
            taxRules,
            (i, r) ->
                new TaxRuleLine(
                    upper(r.concept()),
                    defaulted(upper(r.region()), "GENERAL"),
                    defaulted(upper(r.counterparty()), "ANY"),
                    defaulted(upper(r.condition()), "ANY"),
                    decimal("taxRules[" + i + "].rate", r.rate(), errors),
                    upper(r.basis()),
                    upper(r.period()),
                    r.validFrom(),
                    r.validTo(),
                    trim(r.legalReference())));
    List<FeeRuleLine> fees =
        mapIndexed(
            feeRules,
            (i, r) -> {
              String at = "feeRules[" + i + "]";
              return new FeeRuleLine(
                  upper(r.planCode()),
                  upper(r.market()),
                  defaulted(upper(r.instrument()), "ANY"),
                  upper(r.component()),
                  defaulted(upper(r.side()), "ANY"),
                  defaulted(upper(r.liquidityRole()), "ANY"),
                  defaulted(upper(r.tierBasis()), "NONE"),
                  upper(r.tierUnit()),
                  decimal(at + ".tierLower", r.tierLower(), errors),
                  r.tierLowerInclusive() == null || r.tierLowerInclusive(),
                  decimal(at + ".tierUpper", r.tierUpper(), errors),
                  r.tierUpperInclusive() == null || r.tierUpperInclusive(),
                  decimal(at + ".rate", r.rate(), errors),
                  decimal(at + ".amount", r.amount(), errors),
                  decimal(at + ".minPerOrder", r.minPerOrder(), errors),
                  decimal(at + ".maxPctOfTrade", r.maxPctOfTrade(), errors),
                  upper(r.currency()),
                  upper(r.rounding()),
                  Boolean.TRUE.equals(r.vatApplies()),
                  upper(r.vatBase()),
                  r.validFrom(),
                  r.validTo());
            });
    List<PlanLine> planLines =
        mapIndexed(
            plans,
            (i, p) ->
                new PlanLine(
                    upper(p.planCode()),
                    trim(p.displayName()),
                    defaulted(upper(p.eligibility()), "ANY")));
    if (!errors.isEmpty()) {
      throw new RatebookBadRequestException(errors);
    }
    return new RatebookDraft(
        sourceReference,
        sourceUrl,
        sourceCapturedAt,
        evidenceSha256,
        notes,
        retroactiveReason,
        tax,
        fees,
        planLines);
  }

  private interface IndexedMapper<T, R> {
    R map(int index, T item);
  }

  private static <T, R> List<R> mapIndexed(List<T> items, IndexedMapper<T, R> mapper) {
    if (items == null) {
      return List.of();
    }
    List<R> result = new ArrayList<>(items.size());
    for (int i = 0; i < items.size(); i++) {
      result.add(mapper.map(i, items.get(i)));
    }
    return result;
  }

  private static BigDecimal decimal(String field, String raw, List<String> errors) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    if (!DECIMAL.matcher(raw.trim()).matches()) {
      errors.add(field + " debe ser un decimal en texto, por ejemplo \"0.0025\"");
      return null;
    }
    return new BigDecimal(raw.trim());
  }

  private static String upper(String raw) {
    return raw == null || raw.isBlank() ? null : raw.trim().toUpperCase(java.util.Locale.ROOT);
  }

  private static String trim(String raw) {
    return raw == null ? null : raw.trim();
  }

  private static String defaulted(String value, String fallback) {
    return value == null ? fallback : value;
  }
}
