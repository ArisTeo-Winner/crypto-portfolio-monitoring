package com.mx.cryptomonitor.user.infrastructure.inbound.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.shared.event.AuditEntry;
import com.mx.cryptomonitor.shared.event.AuditOutcome;
import com.mx.cryptomonitor.shared.event.AuditTrailEvent;
import com.mx.cryptomonitor.user.application.port.in.RecordAuditEntryUseCase;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@ExtendWith(MockitoExtension.class)
class AuditTrailEventListenerTest {

  @Mock private RecordAuditEntryUseCase recordAuditEntry;

  private SimpleMeterRegistry meterRegistry;
  private AuditTrailEventListener listener;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    listener = new AuditTrailEventListener(recordAuditEntry, meterRegistry);
  }

  @Test
  void durableWriteCountsAsPersisted() {
    AuditEntry entry = entry();

    listener.onDurable(new AuditTrailEvent.Durable(entry));

    verify(recordAuditEntry).record(entry);
    assertThat(count(AuditTrailEventListener.PERSISTED, "durable")).isEqualTo(1.0);
  }

  @Test
  void durableFailureIsRethrownSoThePublicationStaysIncomplete() {
    AuditEntry entry = entry();
    doThrow(new IllegalStateException("db down")).when(recordAuditEntry).record(entry);

    assertThatThrownBy(() -> listener.onDurable(new AuditTrailEvent.Durable(entry)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(count(AuditTrailEventListener.FAILED, "durable")).isEqualTo(1.0);
  }

  @Test
  void bestEffortFailureIsSwallowedAndCounted() {
    AuditEntry entry = entry();
    doThrow(new IllegalStateException("db down")).when(recordAuditEntry).record(entry);

    assertThatCode(() -> listener.onBestEffort(new AuditTrailEvent.BestEffort(entry)))
        .doesNotThrowAnyException();
    assertThat(count(AuditTrailEventListener.FAILED, "best-effort")).isEqualTo(1.0);
  }

  private double count(String name, String tier) {
    return meterRegistry.counter(name, "tier", tier).count();
  }

  private static AuditEntry entry() {
    return new AuditEntry(
        1,
        UUID.randomUUID(),
        Instant.parse("2026-11-19T23:45:00Z"),
        null,
        "AUTH_LOGIN_FAILED",
        AuditOutcome.FAILURE,
        "Authentication failed",
        "203.0.113.5",
        "JUnit",
        null,
        null);
  }
}
