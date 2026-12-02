package com.mx.cryptomonitor.tax.application.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.CostingMethod;
import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.RealizedGain;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.tax.application.port.in.CalculateAnnualEquityTaxUseCase;
import com.mx.cryptomonitor.tax.domain.model.AnnualRegimeTax;
import com.mx.cryptomonitor.tax.domain.model.TaxRates;
import com.mx.cryptomonitor.tax.domain.model.TaxRegime;
import com.mx.cryptomonitor.tax.domain.model.TaxableSale;
import com.mx.cryptomonitor.tax.domain.service.EquityTaxAggregator;
import com.mx.cryptomonitor.tax.domain.service.TaxRegimeResolver;

/**
 * Orquesta el reporte fiscal anual de acciones (ADR-0017 F1): pide a portfolio las ganancias
 * realizadas con cada método de costeo, rutea cada venta a su régimen y delega la agregación al
 * {@link EquityTaxAggregator}. El costeo lo fija el régimen —bolsa MX usa costo promedio (ACB), US
 * usa FIFO—, que es precisamente lo que prescriben el Art. 129 y la constancia de GBM para bolsa.
 */
@Slf4j
@Service
public class AnnualEquityTaxService implements CalculateAnnualEquityTaxUseCase {

  private static final String CURRENCY = "MXN";
  private static final String DISCLAIMER =
      "Estimación de verificación, NO asesoría fiscal ni sustituto de la declaración. Tasas y"
          + " artículos (Art. 129 LISR, 10% cedular) a validar con un fiscalista. GBM ya retiene y"
          + " reporta bolsa: coteje este reporte contra su constancia anual. Un régimen sin tasa"
          + " confirmada se marca para revisión y no estima impuesto.";

  static final String SOURCE_RATEBOOK = "RATEBOOK";
  static final String SOURCE_CONFIGURATION = "CONFIGURATION";

  private final RealizedGainsQueryPort realizedGainsQueryPort;
  private final TaxRegimeResolver regimeResolver = new TaxRegimeResolver();
  private final TaxRates configuredRates;
  private final RateQueryPort rateQuery;

  public AnnualEquityTaxService(RealizedGainsQueryPort realizedGainsQueryPort) {
    this(realizedGainsQueryPort, null, null);
  }

  public AnnualEquityTaxService(RealizedGainsQueryPort realizedGainsQueryPort, TaxRates taxRates) {
    this(realizedGainsQueryPort, taxRates, null);
  }

  /**
   * @param taxRates tasas cedulares configuradas (ADR-0040 F5); null = las de siempre. Respaldo
   *     mientras conviven con el tarifario (ADR-0047 D8.2)
   * @param rateQuery reglas fiscales publicadas (ADR-0047); null = solo la configuración
   */
  @Autowired
  public AnnualEquityTaxService(
      RealizedGainsQueryPort realizedGainsQueryPort, TaxRates taxRates, RateQueryPort rateQuery) {
    this.realizedGainsQueryPort = realizedGainsQueryPort;
    this.configuredRates = taxRates == null ? TaxRates.defaults() : taxRates;
    this.rateQuery = rateQuery;
  }

  @Override
  public AnnualEquityTaxReport calculate(UUID userId, int fiscalYear) {
    List<TaxableSale> sales = new ArrayList<>();
    collect(
        realizedGainsQueryPort.realizedGains(userId, CostingMethod.AVERAGE_COST),
        TaxRegime.MX_BOLSA,
        sales);
    collect(
        realizedGainsQueryPort.realizedGains(userId, CostingMethod.FIFO),
        TaxRegime.US_EQUITY,
        sales);

    Optional<TaxRuleView> publishedBolsa = publishedCedularRate(fiscalYear);
    EquityTaxAggregator aggregator = new EquityTaxAggregator(ratesFor(publishedBolsa));
    List<RegimeTaxLine> lines =
        aggregator.aggregate(sales, fiscalYear).stream()
            .map(result -> toLine(result, publishedBolsa))
            .toList();
    return new AnnualEquityTaxReport(fiscalYear, lines, DISCLAIMER);
  }

  /**
   * ISR cedular de bolsa (Art. 129) vigente en el año fiscal (ADR-0047 D6): la regla se lee al 1 de
   * enero, porque el impuesto es anual y se calcula una sola vez sobre la ganancia neta del año.
   */
  private Optional<TaxRuleView> publishedCedularRate(int fiscalYear) {
    if (rateQuery == null) {
      return Optional.empty();
    }
    Optional<TaxRuleView> rule =
        rateQuery.taxRule(
            "MX", "ISR_CEDULAR_EQUITY", "GENERAL", "ANY", "ANY", LocalDate.of(fiscalYear, 1, 1));
    if (rule.isEmpty()) {
      log.warn(
          "Sin ISR cedular publicado para {}: se usa tax.cedular-rate.MX_BOLSA", fiscalYear);
    }
    return rule;
  }

  /** La tasa publicada reemplaza a la configurada solo en bolsa MX; los demás regímenes igual. */
  private TaxRates ratesFor(Optional<TaxRuleView> publishedBolsa) {
    if (publishedBolsa.isEmpty()) {
      return configuredRates;
    }
    Map<TaxRegime, BigDecimal> merged = new EnumMap<>(TaxRegime.class);
    for (TaxRegime regime : TaxRegime.values()) {
      configuredRates.cedularRate(regime).ifPresent(rate -> merged.put(regime, rate));
    }
    merged.put(TaxRegime.MX_BOLSA, publishedBolsa.get().rate());
    return new TaxRates(merged);
  }

  private void collect(List<RealizedGain> gains, TaxRegime expected, List<TaxableSale> target) {
    for (RealizedGain gain : gains) {
      if (regimeResolver.resolve(gain.assetType(), gain.currency(), gain.mic()) == expected) {
        target.add(
            new TaxableSale(
                expected, gain.assetSymbol(), gain.saleDate().getYear(), gain.realizedAmount()));
      }
    }
  }

  private RegimeTaxLine toLine(AnnualRegimeTax result, Optional<TaxRuleView> publishedBolsa) {
    boolean fromRatebook = result.regime() == TaxRegime.MX_BOLSA && publishedBolsa.isPresent();
    String rateSource =
        result.cedularRate() == null ? null : fromRatebook ? SOURCE_RATEBOOK : SOURCE_CONFIGURATION;
    return new RegimeTaxLine(
        result.regime().name(),
        CURRENCY,
        result.grossGain(),
        result.grossLoss(),
        result.netResult(),
        result.taxableBase(),
        result.lossCarryforward(),
        result.cedularRate(),
        result.estimatedTax(),
        regimeResolver.custodyOf(result.regime()).name(),
        result.cedularRate() == null,
        rateSource,
        fromRatebook ? publishedBolsa.get().publicationId() : null,
        fromRatebook ? publishedBolsa.get().version() : null);
  }
}
