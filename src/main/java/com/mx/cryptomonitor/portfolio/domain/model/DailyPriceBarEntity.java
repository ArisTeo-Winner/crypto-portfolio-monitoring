package com.mx.cryptomonitor.portfolio.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Cierre crudo de una sesión terminada (ADR-0034 rev. 2). No cambia: se guarda una sola vez y los
 * splits se aplican al leer.
 */
@Entity
@Table(name = "daily_price_bar")
@IdClass(DailyPriceBarId.class)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DailyPriceBarEntity {

  @Id
  @Column(name = "market", nullable = false, length = 4)
  private String market;

  @Id
  @Column(name = "symbol", nullable = false, length = 30)
  private String symbol;

  @Id
  @Column(name = "bar_date", nullable = false)
  private LocalDate barDate;

  @Column(name = "close", nullable = false, precision = 20, scale = 8)
  private BigDecimal close;

  @Column(name = "currency", nullable = false, length = 3)
  private String currency;

  @Column(name = "provider", nullable = false, length = 40)
  private String provider;

  @Column(name = "fetched_at", nullable = false)
  private OffsetDateTime fetchedAt;
}
