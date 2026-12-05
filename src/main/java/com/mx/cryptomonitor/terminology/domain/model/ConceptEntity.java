package com.mx.cryptomonitor.terminology.domain.model;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Fila de {@code terminology.concept}. Solo lectura: se edita por migración (ADR-0049 D2). */
@Entity
@Immutable
@Table(schema = "terminology", name = "concept")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConceptEntity {

  @Id
  @Column(name = "id", nullable = false, length = 100)
  private String id;

  @Column(name = "status", nullable = false, length = 16)
  private String status;

  @Column(name = "concept_version", nullable = false, length = 20)
  private String conceptVersion;

  @Column(name = "replaced_by", length = 100)
  private String replacedBy;

  @Column(name = "computation_method", length = 300)
  private String computationMethod;

  /** Campos de las respuestas financieras separados por coma, p. ej. {@code summary.costBasis}. */
  @Column(name = "source_fields", length = 300)
  private String sourceFields;

  @Column(name = "inflation_adjusted")
  private Boolean inflationAdjusted;
}
