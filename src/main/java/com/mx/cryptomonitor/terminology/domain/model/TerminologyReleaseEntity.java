package com.mx.cryptomonitor.terminology.domain.model;

import java.time.OffsetDateTime;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Versión publicada del paquete con su changelog legible (R4, FDR-02). */
@Entity
@Immutable
@Table(schema = "terminology", name = "bundle_release")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TerminologyReleaseEntity {

  @Id
  @Column(name = "version", nullable = false, length = 20)
  private String version;

  @Column(name = "released_at", nullable = false)
  private OffsetDateTime releasedAt;

  @Column(name = "changelog", nullable = false, length = 2000)
  private String changelog;
}
