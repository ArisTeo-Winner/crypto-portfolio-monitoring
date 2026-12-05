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

/** Fila de {@code terminology.concept_variant}; los ejes se guardan con su valor del contrato. */
@Entity
@Immutable
@Table(schema = "terminology", name = "concept_variant")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConceptVariantEntity {

  @Id
  @Column(name = "id", nullable = false)
  private UUID id;

  @Column(name = "concept_id", nullable = false, length = 100)
  private String conceptId;

  @Column(name = "locale", nullable = false, length = 8)
  private String locale;

  @Column(name = "region", length = 2)
  private String region;

  @Column(name = "asset_class", length = 16)
  private String assetClass;

  @Column(name = "domain", length = 16)
  private String domain;

  @Column(name = "investor_level", length = 16)
  private String investorLevel;

  @Column(name = "label", nullable = false, length = 120)
  private String label;

  @Column(name = "short_label", length = 60)
  private String shortLabel;

  @Column(name = "definition", nullable = false, length = 600)
  private String definition;
}
