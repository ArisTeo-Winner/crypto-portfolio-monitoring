package com.mx.cryptomonitor.ratebook.domain.model;

import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.ratebook.api.RateQueryPort.FeeRuleView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.PlanView;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.ratebook.api.RatebookKind;

/**
 * Contenido de una versión publicada, listo para la caché (ADR-0047 D7). Una versión publicada no
 * cambia nunca, así que esta copia no puede quedar vieja: se guarda por id sin vencimiento.
 */
public record PublishedSnapshot(
    UUID publicationId,
    RatebookKind kind,
    String scope,
    int version,
    List<TaxRuleView> taxRules,
    List<FeeRuleView> feeRules,
    List<PlanView> plans) {

  public static PublishedSnapshot of(RatebookPublicationEntity p) {
    UUID id = p.getId();
    int version = p.getVersion();
    return new PublishedSnapshot(
        id,
        p.getKind(),
        p.getScopeKey(),
        version,
        p.getTaxRules().stream()
            .map(
                l ->
                    new TaxRuleView(
                        id,
                        version,
                        l.ruleKey(),
                        l.getConcept(),
                        l.getRegion(),
                        l.getCounterparty(),
                        l.getCondition(),
                        l.getRate(),
                        l.getBasis(),
                        l.getPeriod(),
                        l.getValidFrom(),
                        l.getValidTo(),
                        l.getLegalReference()))
            .toList(),
        p.getFeeRules().stream()
            .map(
                l ->
                    new FeeRuleView(
                        id,
                        version,
                        l.ruleKey(),
                        l.getPlanCode(),
                        l.getMarket(),
                        l.getInstrument(),
                        l.getComponent(),
                        l.getSide(),
                        l.getLiquidityRole(),
                        l.getTierBasis(),
                        l.getTierUnit(),
                        l.getTierLower(),
                        l.isTierLowerInclusive(),
                        l.getTierUpper(),
                        l.isTierUpperInclusive(),
                        l.getRate(),
                        l.getAmount(),
                        l.getMinPerOrder(),
                        l.getMaxPctOfTrade(),
                        l.getCurrency(),
                        l.getRounding(),
                        l.isVatApplies(),
                        l.getVatBase(),
                        l.getValidFrom(),
                        l.getValidTo()))
            .toList(),
        p.getPlans().stream()
            .map(l -> new PlanView(l.getPlanCode(), l.getDisplayName(), l.getEligibility()))
            .toList());
  }
}
