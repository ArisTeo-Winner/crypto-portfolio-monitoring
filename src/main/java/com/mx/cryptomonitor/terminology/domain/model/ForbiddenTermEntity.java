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

/** Fila de {@code terminology.forbidden_term}; región y concepto {@code null} = todos. */
@Entity
@Immutable
@Table(schema = "terminology", name = "forbidden_term")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ForbiddenTermEntity {

  @Id
  @Column(name = "id", nullable = false)
  private UUID id;

  @Column(name = "locale", nullable = false, length = 8)
  private String locale;

  @Column(name = "region", length = 2)
  private String region;

  @Column(name = "concept_id", length = 100)
  private String conceptId;

  @Column(name = "term", nullable = false, length = 120)
  private String term;

  @Column(name = "scope", nullable = false, length = 16)
  private String scope;
}
