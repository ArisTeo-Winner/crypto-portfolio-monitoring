package com.mx.cryptomonitor.unit.tax;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.CostingMethod;
import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.RealizedGain;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.tax.application.port.in.CalculateAnnualEquityTaxUseCase.RegimeTaxLine;
import com.mx.cryptomonitor.tax.application.service.AnnualEquityTaxService;
import com.mx.cryptomonitor.tax.domain.model.TaxRates;
import com.mx.cryptomonitor.tax.domain.model.TaxRegime;

/**
 * ADR-0047 D6: el ISR cedular de bolsa sale de la regla publicada para el año fiscal y el reporte
 * dice de qué versión. Sin regla publicada, la configuración de siempre (D8.2).
 */
class AnnualEquityTaxRatebookTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID TAX_MX = UUID.fromString("a0470000-0000-4000-8000-000000000001");

  private final RealizedGainsQueryPort gains = mock(RealizedGainsQueryPort.class);
  private final RateQueryPort rates = mock(RateQueryPort.class);
  // Configuración distinta a la publicada, para saber de dónde salió la tasa.
  private final TaxRates configured =
      new TaxRates(Map.of(TaxRegime.MX_BOLSA, new BigDecimal("0.12")));

  @BeforeEach
  void setUp() {
    RealizedGain amx =
        new RealizedGain(
            "AMXB", "STOCK", "MXN", LocalDate.of(2026, 6, 1), new BigDecimal("1000"), "XMEX");
    when(gains.realizedGains(USER, CostingMethod.AVERAGE_COST)).thenReturn(List.of(amx));
    when(gains.realizedGains(USER, CostingMethod.FIFO)).thenReturn(List.of());
  }

  @Test
  void thePublishedCedularRateOfTheFiscalYearIsUsedAndStamped() {
    when(rates.taxRule(
            "MX", "ISR_CEDULAR_EQUITY", "GENERAL", "ANY", "ANY", LocalDate.of(2026, 1, 1)))
        .thenReturn(
            Optional.of(
                new TaxRuleView(
                    TAX_MX,
                    3,
                    "TAX:ISR_CEDULAR_EQUITY:GENERAL:ANY:ANY",
                    "ISR_CEDULAR_EQUITY",
                    "GENERAL",
                    "ANY",
                    "ANY",
                    new BigDecimal("0.10"),
                    "ON_ANNUAL_NET_GAIN",
                    "ANNUAL",
                    LocalDate.of(2014, 1, 1),
                    null,
                    "LISR art. 129")));

    RegimeTaxLine bolsa =
        new AnnualEquityTaxService(gains, configured, rates).calculate(USER, 2026).regimes().get(0);

    assertThat(bolsa.cedularRate()).isEqualByComparingTo("0.10");
    assertThat(bolsa.estimatedTax()).isEqualByComparingTo("100.00");
    assertThat(bolsa.rateSource()).isEqualTo("RATEBOOK");
    assertThat(bolsa.ratePublicationId()).isEqualTo(TAX_MX);
    assertThat(bolsa.rateVersion()).isEqualTo(3);
  }

  @Test
  void withoutAPublishedRuleTheConfiguredRateStillApplies() {
    when(rates.taxRule(
            "MX", "ISR_CEDULAR_EQUITY", "GENERAL", "ANY", "ANY", LocalDate.of(2026, 1, 1)))
        .thenReturn(Optional.empty());

    RegimeTaxLine bolsa =
        new AnnualEquityTaxService(gains, configured, rates).calculate(USER, 2026).regimes().get(0);

    assertThat(bolsa.cedularRate()).isEqualByComparingTo("0.12");
    assertThat(bolsa.rateSource()).isEqualTo("CONFIGURATION");
    assertThat(bolsa.ratePublicationId()).isNull();
  }
}
