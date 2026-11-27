package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.LocalDate;
import java.time.LocalTime;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Un día de cierre dentro de una publicación del calendario oficial (ADR-0043 D1). */
@Embeddable
@Getter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class PublicationDay {

  @Column(name = "holiday_date", nullable = false)
  private LocalDate holidayDate;

  @Column(name = "name", nullable = false, length = 120)
  private String name;

  @Column(name = "early_close")
  private LocalTime earlyClose;
}
