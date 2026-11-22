package com.mx.cryptomonitor.tax.infrastructure.configuration;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.mx.cryptomonitor.tax.domain.model.TaxRates;
import com.mx.cryptomonitor.tax.domain.model.TaxRegime;

import lombok.extern.slf4j.Slf4j;

/**
 * Tasas cedulares por régimen desde configuración (ADR-0040 F5): {@code
 * tax.cedular-rate.<REGIMEN>=0.10}. Un régimen sin propiedad conserva la tasa del enum (hoy solo
 * {@code MX_BOLSA}); una propiedad vacía la quita. Las cifras las confirma el contador.
 */
@Configuration
@Slf4j
public class TaxRatesConfig {

  @Bean
  public TaxRates taxRates(Environment environment) {
    Map<TaxRegime, BigDecimal> rates = new EnumMap<>(TaxRegime.class);
    for (TaxRegime regime : TaxRegime.values()) {
      String key = "tax.cedular-rate." + regime.name();
      if (!environment.containsProperty(key)) {
        regime.cedularRate().ifPresent(rate -> rates.put(regime, rate));
        continue;
      }
      String raw = environment.getProperty(key, "").trim();
      if (raw.isEmpty()) {
        continue;
      }
      try {
        rates.put(regime, new BigDecimal(raw));
      } catch (NumberFormatException ex) {
        log.warn("Tasa cedular invalida en {}: se ignora y el regimen queda sin tasa", key);
      }
    }
    return new TaxRates(rates);
  }
}
