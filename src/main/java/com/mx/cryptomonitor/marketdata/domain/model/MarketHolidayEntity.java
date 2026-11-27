package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Festivo/cierre bursátil de un mercado (ADR-0012). {@code earlyClose} null = cierre total del día;
 * no-null = medio día (cierre anticipado a esa hora local). ADR-0042: modelo de lectura conciliado
 * a partir de {@code market_holiday_observation}; solo contiene los días que se aplican.
 */
@Entity
@Table(name = "market_holiday")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MarketHolidayEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @Column(name = "market", nullable = false, length = 16)
  private String market;

  @Column(name = "holiday_date", nullable = false)
  private LocalDate holidayDate;

  @Column(name = "name", nullable = false, length = 80)
  private String name;

  @Column(name = "early_close")
  private LocalTime earlyClose;

  /** ADR-0042 D2: CONFIRMED, PROVISIONAL u OVERRIDE. */
  @Builder.Default
  @Column(name = "status", nullable = false, length = 12)
  private String status = ResolutionStatus.CONFIRMED.name();

  /** Fuentes que sostienen el día, separadas por coma (p. ej. {@code BMV_RULES,FMP}). */
  @Builder.Default
  @Column(name = "sources", nullable = false, length = 120)
  private String sources = HolidaySource.SEED.name();

  @Column(name = "resolved_at")
  private Instant resolvedAt;
}
