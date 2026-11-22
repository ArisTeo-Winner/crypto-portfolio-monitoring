package com.mx.cryptomonitor.transaction.domain.dividend;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Tasas de retencion de la cadena fiscal de dividendos (ADR-0014 F3c). Value object inmutable,
 * externalizado desde configuracion ({@code dividend.tax.*}); {@link #standard()} usa las tasas por
 * defecto del caso US via W-8BEN (10%) + Mexico (10% sobre el neto despues de la retencion US).
 *
 * <p>El orden importa: Mexico retiene sobre el ingreso <b>despues</b> de la retencion de origen, no
 * sobre el bruto (doble retencion en cadena, validado contra comprobantes GBM/DriveWealth).
 *
 * <p>ADR-0040 F5: la retencion de origen depende del pais del emisor ({@code sourceRateByCountry}).
 * Un dividendo de una emisora mexicana no lleva retencion extranjera; antes se le aplicaba el 10%
 * de EUA a todos.
 *
 * @param sourceWithholdingRate tasa de origen de EUA (W-8BEN); se usa si EUA no esta en la tabla
 * @param sourceRateByCountry pais de origen (ISO, {@code US}, {@code MX}) → tasa de origen
 */
public record DividendTaxRates(
    BigDecimal sourceWithholdingRate,
    BigDecimal localWithholdingRate,
    Map<String, BigDecimal> sourceRateByCountry) {

  public DividendTaxRates {
    Map<String, BigDecimal> table = new HashMap<>();
    if (sourceRateByCountry != null) {
      sourceRateByCountry.forEach(
          (country, rate) -> {
            if (country != null && rate != null) {
              table.put(country.trim().toUpperCase(Locale.ROOT), rate);
            }
          });
    }
    if (sourceWithholdingRate != null) {
      table.putIfAbsent("US", sourceWithholdingRate);
    }
    table.putIfAbsent("MX", BigDecimal.ZERO);
    sourceRateByCountry = Map.copyOf(table);
  }

  public DividendTaxRates(BigDecimal sourceWithholdingRate, BigDecimal localWithholdingRate) {
    this(sourceWithholdingRate, localWithholdingRate, null);
  }

  public static DividendTaxRates standard() {
    return new DividendTaxRates(new BigDecimal("0.10"), new BigDecimal("0.10"));
  }

  /** Tasa de origen configurada para el pais; vacio si no esta en la tabla. */
  public Optional<BigDecimal> sourceRateFor(String country) {
    if (country == null || country.isBlank()) {
      return Optional.empty();
    }
    return Optional.ofNullable(sourceRateByCountry.get(country.trim().toUpperCase(Locale.ROOT)));
  }
}
