package com.mx.cryptomonitor.ratebook.domain.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Evento de uso ya contado: la entrega es al menos una vez y no debe contar dos veces. */
@Entity
@Table(schema = "ratebook", name = "rate_usage_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RateUsageEventEntity {

  @Id
  @Column(name = "event_id", nullable = false, updatable = false)
  private UUID eventId;

  @Column(name = "received_at", nullable = false, updatable = false)
  private Instant receivedAt;

  public RateUsageEventEntity(UUID eventId, Instant receivedAt) {
    this.eventId = eventId;
    this.receivedAt = receivedAt;
  }
}
