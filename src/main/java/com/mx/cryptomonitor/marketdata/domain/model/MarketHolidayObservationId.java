package com.mx.cryptomonitor.marketdata.domain.model;

import java.io.Serializable;
import java.time.LocalDate;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/** Llave de {@link MarketHolidayObservationEntity}: una observación por mercado, día y fuente. */
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class MarketHolidayObservationId implements Serializable {

  private String market;
  private LocalDate holidayDate;
  private HolidaySource source;
}
