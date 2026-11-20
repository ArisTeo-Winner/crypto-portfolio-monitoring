package com.mx.cryptomonitor.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.mx.cryptomonitor.shared.event.AuditEntry;
import com.mx.cryptomonitor.shared.event.AuditOutcome;
import com.mx.cryptomonitor.shared.event.AuditTrailEvent;
import com.mx.cryptomonitor.user.application.port.out.AuditLogPersistencePort;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;

import jakarta.servlet.http.HttpServletRequest;

@ExtendWith(MockitoExtension.class)
class AuditLogServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-19T23:45:00Z");

  @Mock private AuditLogPersistencePort auditLogPersistencePort;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private HttpServletRequest request;

  private AuditLogService auditLogService;

  @BeforeEach
  void setUp() {
    auditLogService =
        new AuditLogService(
            auditLogPersistencePort, eventPublisher, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @AfterEach
  void cleanup() {
    RequestContextHolder.resetRequestAttributes();
    MDC.clear();
  }

  @Test
  void successIsPublishedAsDurableWithContextCapturedOnCallerThread() {
    UUID userId = UUID.randomUUID();
    when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.5, 10.0.0.1");
    when(request.getHeader("User-Agent")).thenReturn("JUnit");
    MDC.put("traceId", "trace-1");
    MDC.put("requestId", "req-1");

    auditLogService.log(
        AuditEventType.AUTH_LOGIN_SUCCESS, "Authentication succeeded", userId, request);

    AuditTrailEvent event = publishedEvent();
    assertThat(event).isInstanceOf(AuditTrailEvent.Durable.class);
    AuditEntry entry = event.entry();
    assertThat(entry.schemaVersion()).isEqualTo(AuditEntry.CURRENT_SCHEMA_VERSION);
    assertThat(entry.eventId()).isNotNull();
    assertThat(entry.occurredAt()).isEqualTo(NOW);
    assertThat(entry.actorId()).isEqualTo(userId);
    assertThat(entry.eventType()).isEqualTo("AUTH_LOGIN_SUCCESS");
    assertThat(entry.outcome()).isEqualTo(AuditOutcome.SUCCESS);
    assertThat(entry.description()).isEqualTo("Authentication succeeded");
    assertThat(entry.ipAddress()).isEqualTo("203.0.113.5");
    assertThat(entry.userAgent()).isEqualTo("JUnit");
    assertThat(entry.traceId()).isEqualTo("trace-1");
    assertThat(entry.requestId()).isEqualTo("req-1");
  }

  @Test
  void logDoesNotTouchTheDatabaseOnTheCallerThread() {
    auditLogService.log(AuditEventType.TRANSACTION_CREATE_SUCCESS, "Created", UUID.randomUUID());

    verifyNoInteractions(auditLogPersistencePort);
  }

  @Test
  void failureIsPublishedAsBestEffortResolvingRemoteAddressFromRequestContext() {
    when(request.getHeader("X-Forwarded-For")).thenReturn(null);
    when(request.getHeader("X-Real-IP")).thenReturn(null);
    when(request.getRemoteAddr()).thenReturn("127.0.0.1");
    when(request.getHeader("User-Agent")).thenReturn("JUnit-UA");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    auditLogService.log(AuditEventType.TOKEN_REFRESH_FAILED, "Refresh failed", null);

    AuditTrailEvent event = publishedEvent();
    assertThat(event).isInstanceOf(AuditTrailEvent.BestEffort.class);
    assertThat(event.entry().outcome()).isEqualTo(AuditOutcome.FAILURE);
    assertThat(event.entry().actorId()).isNull();
    assertThat(event.entry().ipAddress()).isEqualTo("127.0.0.1");
    assertThat(event.entry().userAgent()).isEqualTo("JUnit-UA");
  }

  @Test
  void withoutRequestIpAndUserAgentAreEmptyNotNull() {
    auditLogService.log(AuditEventType.TOKEN_REFRESH_SUCCESS, "  ", null);

    AuditEntry entry = publishedEvent().entry();
    assertThat(entry.ipAddress()).isEmpty();
    assertThat(entry.userAgent()).isEmpty();
    assertThat(entry.description()).isEqualTo("No description");
  }

  @Test
  void longValuesAreTruncatedToColumnLimits() {
    when(request.getHeader("X-Forwarded-For")).thenReturn("9".repeat(100));
    when(request.getHeader("User-Agent")).thenReturn("u".repeat(3000));

    auditLogService.log(AuditEventType.AUTH_LOGIN_FAILED, "d".repeat(3000), null, request);

    AuditEntry entry = publishedEvent().entry();
    assertThat(entry.ipAddress()).hasSize(64);
    assertThat(entry.userAgent()).hasSize(2048);
    assertThat(entry.description()).hasSize(2048);
  }

  @Test
  void recordDelegatesToPersistencePort() {
    AuditEntry entry =
        new AuditEntry(
            1,
            UUID.randomUUID(),
            NOW,
            null,
            "AUTH_LOGOUT_SUCCESS",
            AuditOutcome.SUCCESS,
            "Logout completed",
            "",
            "",
            null,
            null);

    auditLogService.record(entry);

    verify(auditLogPersistencePort).persist(entry);
  }

  private AuditTrailEvent publishedEvent() {
    ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
    verify(eventPublisher).publishEvent(captor.capture());
    return (AuditTrailEvent) captor.getValue();
  }
}
