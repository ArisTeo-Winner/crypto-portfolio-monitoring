package com.mx.cryptomonitor.transaction.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.transaction.domain.dividend.DividendTaxBreakdown;
import com.mx.cryptomonitor.transaction.domain.dividend.DividendTaxCalculator;
import com.mx.cryptomonitor.transaction.domain.dividend.DividendTaxRates;

/** Retención de dividendos por país de origen (ADR-0040 F5). */
class DividendOriginWithholdingTest {

  private final DividendTaxCalculator calculator = new DividendTaxCalculator();

  @Test
  void usIssuerKeepsTheW8BenChainAndMexicanIssuerHasNoForeignWithholding() {
    DividendTaxBreakdown googl =
        calculator.cashDividend(BigDecimal.ONE, new BigDecimal("0.20"), "US");
    DividendTaxBreakdown amx =
        calculator.cashDividend(new BigDecimal("100"), new BigDecimal("0.50"), "MX");

    // EUA 10% y luego México 10% sobre el neto (igual que antes de F5).
    assertThat(googl.sourceWithheld()).isEqualByComparingTo("0.02");
    assertThat(googl.localWithheld()).isEqualByComparingTo("0.018");
    // Emisora mexicana: sin retención de origen; solo la mexicana sobre el bruto.
    assertThat(amx.sourceWithheld()).isEqualByComparingTo("0");
    assertThat(amx.localWithheld()).isEqualByComparingTo("5.00");
    assertThat(amx.netReceived()).isEqualByComparingTo("45.00");
  }

  @Test
  void countryWithoutConfiguredRateUsesTheUsRateAsBeforeF5() {
    DividendTaxBreakdown unknown =
        calculator.cashDividend(BigDecimal.ONE, new BigDecimal("1.00"), null);

    assertThat(unknown.sourceWithheld()).isEqualByComparingTo("0.10");
  }

  @Test
  void theTableComesFromConfiguration() {
    DividendTaxCalculator configured =
        new DividendTaxCalculator(
            new DividendTaxRates(
                new BigDecimal("0.10"),
                new BigDecimal("0.10"),
                Map.of("us", new BigDecimal("0.30"))));

    assertThat(configured.cashDividend(BigDecimal.ONE, BigDecimal.ONE, "US").sourceWithheld())
        .isEqualByComparingTo("0.30");
    assertThat(configured.cashDividend(BigDecimal.ONE, BigDecimal.ONE, "MX").sourceWithheld())
        .isEqualByComparingTo("0");
  }

  @Test
  void originComesFromTheListingThatPaysTheDividend() {
    assertThat(DividendOriginCountry.of("USD", null)).isEqualTo("US");
    assertThat(DividendOriginCountry.of("MXN", null)).isEqualTo("MX");
    assertThat(DividendOriginCountry.of(null, "BMV")).isEqualTo("MX");
    assertThat(DividendOriginCountry.of("EUR", null)).isNull();
  }
}
