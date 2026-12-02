package com.mx.cryptomonitor.ratebook.application.service;

import static com.mx.cryptomonitor.ratebook.application.dto.response.RatebookPublicationResponse.text;

import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookOverviewResponse;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookPublicationResponse;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookPublicationEntity;

/** Entidad → respuesta. Manual: son copias planas y así no se expone ninguna entidad. */
final class RatebookViews {

  private RatebookViews() {}

  static RatebookPublicationResponse toResponse(
      RatebookPublicationEntity p, RatebookPublicationResponse.Preview preview) {
    return new RatebookPublicationResponse(
        p.getId(),
        p.getKind(),
        p.getScopeKey(),
        p.getVersion(),
        p.getStatus().name(),
        p.getSourceReference(),
        p.getSourceUrl(),
        p.getSourceCapturedAt(),
        p.getEvidenceSha256(),
        p.getNotes(),
        p.getRetroactiveReason(),
        p.getCreatedBy(),
        p.getCreatedAt(),
        p.getPublishedBy(),
        p.getPublishedAt(),
        p.getCloseReason(),
        p.getSupersedesId(),
        p.getRowVersion() == null ? 0 : p.getRowVersion(),
        p.getTaxRules().stream()
            .map(
                l ->
                    new RatebookPublicationResponse.TaxRule(
                        l.ruleKey(),
                        l.getConcept(),
                        l.getRegion(),
                        l.getCounterparty(),
                        l.getCondition(),
                        text(l.getRate()),
                        l.getBasis(),
                        l.getPeriod(),
                        l.getValidFrom(),
                        l.getValidTo(),
                        l.getLegalReference()))
            .toList(),
        p.getFeeRules().stream()
            .map(
                l ->
                    new RatebookPublicationResponse.FeeRule(
                        l.ruleKey(),
                        l.getPlanCode(),
                        l.getMarket(),
                        l.getInstrument(),
                        l.getComponent(),
                        l.getSide(),
                        l.getLiquidityRole(),
                        l.getTierBasis(),
                        l.getTierUnit(),
                        text(l.getTierLower()),
                        l.isTierLowerInclusive(),
                        text(l.getTierUpper()),
                        l.isTierUpperInclusive(),
                        text(l.getRate()),
                        text(l.getAmount()),
                        text(l.getMinPerOrder()),
                        text(l.getMaxPctOfTrade()),
                        l.getCurrency(),
                        l.getRounding(),
                        l.isVatApplies(),
                        l.getVatBase(),
                        l.getValidFrom(),
                        l.getValidTo()))
            .toList(),
        p.getPlans().stream()
            .map(
                l ->
                    new RatebookPublicationResponse.Plan(
                        l.getPlanCode(), l.getDisplayName(), l.getEligibility()))
            .toList(),
        preview);
  }

  static RatebookOverviewResponse.Entry toEntry(RatebookPublicationEntity p) {
    return new RatebookOverviewResponse.Entry(
        p.getId(),
        p.getVersion(),
        p.getStatus().name(),
        p.getSourceReference(),
        p.getCreatedAt(),
        p.getPublishedAt(),
        p.getRowVersion() == null ? 0 : p.getRowVersion());
  }
}
