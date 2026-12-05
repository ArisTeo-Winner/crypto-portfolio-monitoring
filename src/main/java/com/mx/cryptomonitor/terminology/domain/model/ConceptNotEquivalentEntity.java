package com.mx.cryptomonitor.terminology.domain.model;

import java.util.UUID;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Par de conceptos que no deben confundirse (FDR-03 {@code notEquivalentTo}). */
@Entity
@Immutable
@Table(schema = "terminology", name = "concept_not_equivalent")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConceptNotEquivalentEntity {

  @Id
  @Column(name = "id", nullable = false)
  private UUID id;

  @Column(name = "concept_id", nullable = false, length = 100)
  private String conceptId;

  @Column(name = "other_concept_id", nullable = false, length = 100)
  private String otherConceptId;
}
