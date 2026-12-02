package com.mx.cryptomonitor.ratebook.domain.model;

import java.time.LocalDate;
import java.util.List;

/**
 * Lo que captura el administrador en un borrador (ADR-0047 D3), ya convertido a líneas. Las tasas
 * ya llegan como decimales exactos: el texto se parsea en la capa REST.
 */
public record RatebookDraft(
    String sourceReference,
    String sourceUrl,
    LocalDate sourceCapturedAt,
    String evidenceSha256,
    String notes,
    String retroactiveReason,
    List<TaxRuleLine> taxRules,
    List<FeeRuleLine> feeRules,
    List<PlanLine> plans) {

  public RatebookDraft {
    taxRules = taxRules == null ? List.of() : List.copyOf(taxRules);
    feeRules = feeRules == null ? List.of() : List.copyOf(feeRules);
    plans = plans == null ? List.of() : List.copyOf(plans);
  }

  public boolean hasNoLines() {
    return taxRules.isEmpty() && feeRules.isEmpty() && plans.isEmpty();
  }

  /** El mismo borrador con las líneas de otra versión (copia de la vigente). */
  public RatebookDraft withLinesOf(
      List<TaxRuleLine> tax, List<FeeRuleLine> fees, List<PlanLine> planLines) {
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
}
