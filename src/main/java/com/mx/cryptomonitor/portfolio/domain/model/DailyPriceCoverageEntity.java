package com.mx.cryptomonitor.portfolio.domain.model;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Intervalo contiguo ya preguntado a los proveedores (ADR-0034 D3): lo que existe en él está en
 * {@code daily_price_bar} y no se vuelve a pedir. Antes de {@code coveredFrom} puede haber un tramo
 * que la cadena no alcanzó (D6 rev. 3): {@code headCheckedAt} dice cuándo se preguntó y {@code
 * historyFloor}, si todos los proveedores respondieron, que ninguno tiene datos anteriores.
 */
@Entity
@Table(name = "daily_price_coverage")
@IdClass(DailyPriceCoverageId.class)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DailyPriceCoverageEntity {

  @Id
  @Column(name = "market", nullable = false, length = 4)
  private String market;

  @Id
  @Column(name = "symbol", nullable = false, length = 30)
  private String symbol;

  @Column(name = "covered_from", nullable = false)
  private LocalDate coveredFrom;

  @Column(name = "covered_to", nullable = false)
  private LocalDate coveredTo;

  @Column(name = "history_floor")
  private LocalDate historyFloor;

  @Column(name = "head_checked_at")
  private OffsetDateTime headCheckedAt;

  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt;

  @Version
  @Column(name = "version", nullable = false)
  private Long version;
}
