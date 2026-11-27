package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Evidencia del calendario (ADR-0042 D2): lo que una fuente dijo sobre un día, con su procedencia.
 * Permite recalcular {@code market_holiday} si cambia la política, sin volver a llamar a nadie.
 */
@Entity
@Table(name = "market_holiday_observation")
@IdClass(MarketHolidayObservationId.class)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MarketHolidayObservationEntity {

  @Id
  @Column(name = "market", nullable = false, length = 16)
  private String market;

  @Id
  @Column(name = "holiday_date", nullable = false)
  private LocalDate holidayDate;

  @Id
  @Enumerated(EnumType.STRING)
  @Column(name = "source", nullable = false, length = 24)
  private HolidaySource source;

  @Enumerated(EnumType.STRING)
  @Column(name = "verdict", nullable = false, length = 12)
  private HolidayVerdict verdict;

  @Column(name = "early_close")
  private LocalTime earlyClose;

  @Column(name = "name", length = 80)
  private String name;

  @Column(name = "observed_at", nullable = false)
  private Instant observedAt;

  public HolidayObservation toObservation() {
    return new HolidayObservation(
        Market.valueOf(market), holidayDate, source, verdict, earlyClose, name);
  }
}
