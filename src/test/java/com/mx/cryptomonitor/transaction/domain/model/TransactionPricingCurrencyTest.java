package com.mx.cryptomonitor.transaction.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Moneda del precio de una operación (ADR-0040 F4). */
class TransactionPricingCurrencyTest {

  @Test
  void theOperationCurrencyAlwaysWins() {
    assertThat(tx("USD", "MXN").pricingCurrency()).isEqualTo("USD");
    assertThat(tx("MXN", null).pricingCurrency()).isEqualTo("MXN");
  }

  @Test
  void withoutCurrencyTheListingQuoteCurrencyDecidesForUsAndMexico() {
    assertThat(tx(null, "MXN").pricingCurrency()).isEqualTo("MXN");
    assertThat(tx(" ", "usd").pricingCurrency()).isEqualTo("USD");
  }

  @Test
  void penceAreNotAssumedAndNothingKnownStaysNull() {
    assertThat(tx(null, "GBX").pricingCurrency()).isNull();
    assertThat(tx(null, null).pricingCurrency()).isNull();
  }

  private static Transaction tx(String currency, String quoteCurrency) {
    Transaction t = new Transaction();
    t.setCurrency(currency);
    t.setQuoteCurrency(quoteCurrency);
    return t;
  }
}
