package com.mx.cryptomonitor.portfolio.domain.model;

import java.io.Serializable;
import java.time.LocalDate;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Llave de {@link DailyPriceBarEntity}: un cierre por mercado, símbolo y fecha. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DailyPriceBarId implements Serializable {

  private String market;
  private String symbol;
  private LocalDate barDate;
}
