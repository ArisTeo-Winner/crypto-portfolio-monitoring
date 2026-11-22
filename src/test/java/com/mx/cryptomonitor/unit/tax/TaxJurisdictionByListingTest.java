package com.mx.cryptomonitor.unit.tax;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.CostingMethod;
import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.RealizedGain;
import com.mx.cryptomonitor.tax.application.port.in.CalculateAnnualEquityTaxUseCase.AnnualEquityTaxReport;
import com.mx.cryptomonitor.tax.application.port.in.CalculateAnnualEquityTaxUseCase.RegimeTaxLine;
import com.mx.cryptomonitor.tax.application.service.AnnualEquityTaxService;
import com.mx.cryptomonitor.tax.domain.model.AnnualRegimeTax;
import com.mx.cryptomonitor.tax.domain.model.Custody;
import com.mx.cryptomonitor.tax.domain.model.MarketJurisdiction;
import com.mx.cryptomonitor.tax.domain.model.TaxRates;
import com.mx.cryptomonitor.tax.domain.model.TaxRegime;
import com.mx.cryptomonitor.tax.domain.model.TaxableSale;
import com.mx.cryptomonitor.tax.domain.service.EquityTaxAggregator;
import com.mx.cryptomonitor.tax.domain.service.TaxRegimeResolver;
import com.mx.cryptomonitor.tax.infrastructure.configuration.TaxRatesConfig;

/** Jurisdicción fiscal por bolsa del listado y tasas configurables (ADR-0040 F5). */
class TaxJurisdictionByListingTest {

  private final TaxRegimeResolver resolver = new TaxRegimeResolver();

  @Test
  void theListingExchangeDecidesNotTheCurrency() {
    // Una operación del SIC registrada en dólares sigue siendo bolsa mexicana.
    assertThat(resolver.resolve("STOCK", "USD", "XMEX")).isEqualTo(TaxRegime.MX_BOLSA);
    assertThat(resolver.resolve("ETF", "MXN", "ARCX")).isEqualTo(TaxRegime.US_EQUITY);
    assertThat(resolver.resolve("STOCK", "USD", "xnas")).isEqualTo(TaxRegime.US_EQUITY);
  }

  @Test
  void withoutMicTheCurrencyStillDecidesAsBefore() {
    assertThat(resolver.resolve("STOCK", "MXN", null)).isEqualTo(TaxRegime.MX_BOLSA);
    assertThat(resolver.resolve("STOCK", "USD", " ")).isEqualTo(TaxRegime.US_EQUITY);
  }

  @Test
  void anExchangeWithoutRulesIsUnsupported() {
    assertThat(resolver.resolve("STOCK", "GBP", "XLON")).isEqualTo(TaxRegime.UNSUPPORTED);
    assertThat(resolver.jurisdictionOf("XLON", "USD")).isEqualTo(MarketJurisdiction.OTHER);
  }

  @Test
  void custodyFollowsTheJurisdiction() {
    assertThat(resolver.custodyOf(MarketJurisdiction.MX)).isEqualTo(Custody.DOMESTIC_INTERMEDIARY);
    assertThat(resolver.custodyOf(MarketJurisdiction.US)).isEqualTo(Custody.FOREIGN_CUSTODIAN);
    assertThat(resolver.custodyOf(TaxRegime.MX_BOLSA)).isEqualTo(Custody.DOMESTIC_INTERMEDIARY);
    assertThat(resolver.custodyOf(TaxRegime.CRYPTO)).isEqualTo(Custody.UNKNOWN);
  }

  @Test
  void configuredRatesReplaceTheDefaultsAndAMissingRateMeansNoEstimate() {
    TaxRates rates =
        new TaxRates(
            Map.of(
                TaxRegime.MX_BOLSA,
                new BigDecimal("0.10"),
                TaxRegime.US_EQUITY,
                new BigDecimal("0.20")));
    EquityTaxAggregator aggregator = new EquityTaxAggregator(rates);

    List<AnnualRegimeTax> results =
        aggregator.aggregate(
            List.of(new TaxableSale(TaxRegime.US_EQUITY, "AAPL", 2026, new BigDecimal("1000"))),
            2026);

    assertThat(results.get(0).estimatedTax()).isEqualByComparingTo("200.00");
    assertThat(
            new EquityTaxAggregator(new TaxRates(Map.of()))
                .aggregate(
                    List.of(
                        new TaxableSale(TaxRegime.MX_BOLSA, "AMXB", 2026, new BigDecimal("100"))),
                    2026)
                .get(0)
                .estimatedTax())
        .isNull();
  }

  @Test
  void reportRoutesBySaleExchangeAndFlagsRegimesWithoutConfirmedRate() {
    UUID user = UUID.randomUUID();
    RealizedGainsQueryPort gains = mock(RealizedGainsQueryPort.class);
    // NVDA vendida en el SIC pero registrada en dólares: costo promedio y 10% de bolsa.
    RealizedGain nvdaSic =
        new RealizedGain(
            "NVDA", "STOCK", "USD", LocalDate.of(2026, 6, 1), new BigDecimal("500"), "XMEX");
    RealizedGain crclUs =
        new RealizedGain(
            "CRCL", "STOCK", "USD", LocalDate.of(2026, 8, 1), new BigDecimal("300"), "XNYS");
    when(gains.realizedGains(user, CostingMethod.AVERAGE_COST)).thenReturn(List.of(nvdaSic));
    when(gains.realizedGains(user, CostingMethod.FIFO)).thenReturn(List.of(crclUs));

    AnnualEquityTaxReport report =
        new AnnualEquityTaxService(gains, TaxRates.defaults()).calculate(user, 2026);

    RegimeTaxLine bolsa = line(report, "MX_BOLSA");
    assertThat(bolsa.estimatedTax()).isEqualByComparingTo("50.00");
    assertThat(bolsa.custody()).isEqualTo("DOMESTIC_INTERMEDIARY");
    assertThat(bolsa.requiresReview()).isFalse();

    RegimeTaxLine us = line(report, "US_EQUITY");
    assertThat(us.estimatedTax()).isNull();
    assertThat(us.custody()).isEqualTo("FOREIGN_CUSTODIAN");
    assertThat(us.requiresReview()).isTrue();
    assertThat(report.disclaimer()).contains("revisión");
  }

  @Test
  void ratesComeFromConfigurationAndAnEmptyValueRemovesTheRate() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("tax.cedular-rate.US_EQUITY", "0.15")
            .withProperty("tax.cedular-rate.MX_BOLSA", "");

    TaxRates rates = new TaxRatesConfig().taxRates(environment);

    assertThat(rates.cedularRate(TaxRegime.US_EQUITY)).contains(new BigDecimal("0.15"));
    assertThat(rates.cedularRate(TaxRegime.MX_BOLSA)).isEmpty();
    assertThat(new TaxRatesConfig().taxRates(new MockEnvironment()).cedularRate(TaxRegime.MX_BOLSA))
        .contains(new BigDecimal("0.10"));
  }

  private static RegimeTaxLine line(AnnualEquityTaxReport report, String regime) {
    return report.regimes().stream()
        .filter(l -> l.regime().equals(regime))
        .findFirst()
        .orElseThrow(() -> new AssertionError("Falta el régimen " + regime));
  }
}
