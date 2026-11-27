package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationStateException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Ajuste de un solo día (ADR-0043 D2, ADR-0042 R1): un cierre extraordinario o un falso festivo
 * corregido, con el comunicado de la bolsa como evidencia. Se revoca, no se borra.
 */
@Entity
@Table(name = "market_calendar_override")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MarketCalendarOverrideEntity {

  public static final String ACTIVE = "ACTIVE";
  public static final String REVOKED = "REVOKED";

  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @Column(name = "market", nullable = false, length = 16, updatable = false)
  private String market;

  @Column(name = "override_date", nullable = false, updatable = false)
  private LocalDate overrideDate;

  @Enumerated(EnumType.STRING)
  @Column(name = "verdict", nullable = false, length = 16, updatable = false)
  private HolidayVerdict verdict;

  @Column(name = "early_close", updatable = false)
  private LocalTime earlyClose;

  @Column(name = "reason", nullable = false, length = 500, updatable = false)
  private String reason;

  @Column(name = "evidence_url", nullable = false, length = 512, updatable = false)
  private String evidenceUrl;

  @Column(name = "status", nullable = false, length = 16)
  private String status;

  @Column(name = "created_by", nullable = false, updatable = false)
  private UUID createdBy;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "revoked_by")
  private UUID revokedBy;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @Column(name = "revoke_reason", length = 500)
  private String revokeReason;

  @Column(name = "idempotency_key", length = 80, updatable = false)
  private String idempotencyKey;

  @Version
  @Column(name = "row_version", nullable = false)
  private Long rowVersion;

  public static MarketCalendarOverrideEntity create(
      Market market,
      LocalDate date,
      HolidayVerdict verdict,
      LocalTime earlyClose,
      String reason,
      String evidenceUrl,
      UUID actor,
      Instant now,
      String idempotencyKey) {
    MarketCalendarOverrideEntity override = new MarketCalendarOverrideEntity();
    override.id = UUID.randomUUID();
    override.market = market.name();
    override.overrideDate = date;
    override.verdict = verdict;
    override.earlyClose = earlyClose;
    override.reason = reason.trim();
    override.evidenceUrl = evidenceUrl.trim();
    override.status = ACTIVE;
    override.createdBy = actor;
    override.createdAt = now;
    override.idempotencyKey = idempotencyKey;
    return override;
  }

  public void revoke(UUID actor, Instant now, String reason) {
    if (!ACTIVE.equals(status)) {
      throw new CalendarPublicationStateException("El ajuste ya estaba revocado");
    }
    status = REVOKED;
    revokedBy = actor;
    revokedAt = now;
    revokeReason = reason.trim();
  }

  public Market marketValue() {
    return Market.valueOf(market);
  }

  public HolidayObservation toObservation() {
    return new HolidayObservation(
        marketValue(), overrideDate, HolidaySource.MANUAL, verdict, earlyClose, reason);
  }
}
