package com.mx.cryptomonitor.asset.domain.model;

import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Un listado de un valor en un mercado (ADR-0040 F2). Se busca por {@code (ticker, compositeCode)};
 * una vez resuelto, su identidad es {@code compositeFigi} + {@code mic} + {@code quoteCurrency}.
 */
@Entity
@Table(
    name = "security_listing",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_security_listing_ticker_market",
            columnNames = {"ticker", "composite_code"}))
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SecurityListingEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  @Column(name = "listing_id", nullable = false, updatable = false)
  private UUID listingId;

  @Column(name = "ticker", length = 20, nullable = false)
  private String ticker;

  @Column(name = "composite_code", length = 4, nullable = false)
  private String compositeCode;

  @Column(name = "mic", length = 4)
  private String mic;

  @Column(name = "quote_currency", length = 3)
  private String quoteCurrency;

  @Column(name = "composite_figi", length = 12)
  private String compositeFigi;

  @Column(name = "share_class_figi", length = 12)
  private String shareClassFigi;

  /** Ticker en la bolsa local cuando difiere del nuestro (MELI en el SIC es MELIN). */
  @Column(name = "local_ticker", length = 30)
  private String localTicker;

  @Column(name = "name")
  private String name;

  @Enumerated(EnumType.STRING)
  @Column(name = "figi_status", length = 16, nullable = false)
  private FigiStatus figiStatus;

  @Column(name = "source", length = 20)
  private String source;

  @Builder.Default
  @Column(name = "attempts", nullable = false)
  private int attempts = 0;

  @Column(name = "next_attempt_at")
  private OffsetDateTime nextAttemptAt;

  @Column(name = "resolved_at")
  private OffsetDateTime resolvedAt;

  @Column(name = "created_at", nullable = false, updatable = false)
  private OffsetDateTime createdAt;

  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt;
}
