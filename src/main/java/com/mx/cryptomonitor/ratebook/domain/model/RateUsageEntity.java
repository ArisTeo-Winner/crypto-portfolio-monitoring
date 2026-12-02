package com.mx.cryptomonitor.ratebook.domain.model;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Cuántas veces se aplicó una regla de una versión en una fecha (ADR-0047 D7). Proyección
 * alimentada por {@code RateAppliedEvent}; solo sirve al impacto de la vista previa.
 */
@Entity
@Table(schema = "ratebook", name = "rate_usage")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RateUsageEntity {

  @EmbeddedId private Key id;

  @Column(name = "usage_count", nullable = false)
  private long usageCount;

  public static RateUsageEntity first(UUID publicationId, String ruleKey, LocalDate appliedOn) {
    RateUsageEntity usage = new RateUsageEntity();
    usage.id = new Key(publicationId, ruleKey, appliedOn);
    usage.usageCount = 1;
    return usage;
  }

  public void increment() {
    usageCount++;
  }

  @Embeddable
  @Getter
  @EqualsAndHashCode
  @NoArgsConstructor(access = AccessLevel.PROTECTED)
  @AllArgsConstructor
  public static class Key implements Serializable {

    @Column(name = "publication_id", nullable = false)
    private UUID publicationId;

    @Column(name = "rule_key", nullable = false, length = 160)
    private String ruleKey;

    @Column(name = "applied_on", nullable = false)
    private LocalDate appliedOn;
  }
}
