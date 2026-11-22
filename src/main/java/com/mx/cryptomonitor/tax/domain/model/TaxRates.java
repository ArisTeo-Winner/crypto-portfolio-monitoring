package com.mx.cryptomonitor.tax.domain.model;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Tasa cedular por régimen (ADR-0040 F5). Las tasas las confirma el contador y viven en
 * configuración ({@code tax.cedular-rate.<REGIMEN>}); el código no inventa cifras. Sin tasa
 * configurada, el régimen se reporta sin impuesto estimado y marcado para revisión.
 *
 * <p>Por defecto solo {@link TaxRegime#MX_BOLSA} tiene tasa: el 10% del Art. 129 LISR que ya usaba
 * el reporte, validado contra la constancia de GBM.
 */
public final class TaxRates {

  private final Map<TaxRegime, BigDecimal> rates;

  public TaxRates(Map<TaxRegime, BigDecimal> rates) {
    this.rates = new EnumMap<>(TaxRegime.class);
    if (rates != null) {
      rates.forEach(
          (regime, rate) -> {
            if (regime != null && rate != null) {
              this.rates.put(regime, rate);
            }
          });
    }
  }

  public static TaxRates defaults() {
    Map<TaxRegime, BigDecimal> defaults = new EnumMap<>(TaxRegime.class);
    for (TaxRegime regime : TaxRegime.values()) {
      regime.cedularRate().ifPresent(rate -> defaults.put(regime, rate));
    }
    return new TaxRates(defaults);
  }

  public Optional<BigDecimal> cedularRate(TaxRegime regime) {
    return Optional.ofNullable(rates.get(regime));
  }
}
