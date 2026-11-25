package com.mx.cryptomonitor.portfolio.domain.model;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Llave de {@link DailyPriceCoverageEntity}: una cobertura por mercado y símbolo. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DailyPriceCoverageId implements Serializable {

  private String market;
  private String symbol;
}
