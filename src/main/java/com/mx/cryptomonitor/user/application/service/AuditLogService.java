package com.mx.cryptomonitor.user.application.service;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.mx.cryptomonitor.shared.event.AuditEntry;
import com.mx.cryptomonitor.shared.event.AuditTrailEvent;
import com.mx.cryptomonitor.user.application.port.in.RecordAuditEntryUseCase;
import com.mx.cryptomonitor.user.application.port.out.AuditLogPersistencePort;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/**
 * ADR-0039: {@link #log} ya no escribe en la base de datos. Captura el contexto en el hilo de la
 * petición y publica un {@link AuditTrailEvent}; la escritura la hace un listener asíncrono después
 * del commit. Así la auditoría no pide una segunda conexión al pool ni registra éxitos de
 * operaciones que terminaron en rollback.
 */
@Service
@RequiredArgsConstructor
public class AuditLogService implements RecordAuditEntryUseCase {

  private static final int MAX_DESCRIPTION_LENGTH = 2048;
  private static final int MAX_USER_AGENT_LENGTH = 2048;
  private static final int MAX_IP_LENGTH = 64;
  private static final String TRACE_ID_KEY = "traceId";
  private static final String REQUEST_ID_KEY = "requestId";

  private final AuditLogPersistencePort auditLogPersistencePort;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  public void log(AuditEventType eventType, String description, UUID userId) {
    log(eventType, description, userId, resolveCurrentRequest());
  }

  public void log(
      AuditEventType eventType, String description, UUID userId, HttpServletRequest request) {
    log(
        eventType,
        description,
        userId,
        extractClientIp(request),
        request != null ? nullToEmpty(request.getHeader("User-Agent")) : "");
  }

  /**
   * Variante para trabajo fuera del hilo de la petición: la IP y el User-Agent se capturan antes
   * con {@link #extractClientIp} y el encabezado, porque el {@link HttpServletRequest} se recicla
   * al responder.
   */
  public void log(
      AuditEventType eventType,
      String description,
      UUID userId,
      String ipAddress,
      String userAgent) {
    AuditEntry entry =
        new AuditEntry(
            AuditEntry.CURRENT_SCHEMA_VERSION,
            UUID.randomUUID(),
            clock.instant(),
            userId,
            eventType.name(),
            eventType.outcome(),
            truncate(safeDefault(description, "No description"), MAX_DESCRIPTION_LENGTH),
            truncate(nullToEmpty(ipAddress), MAX_IP_LENGTH),
            truncate(nullToEmpty(userAgent), MAX_USER_AGENT_LENGTH),
            MDC.get(TRACE_ID_KEY),
            MDC.get(REQUEST_ID_KEY));

    eventPublisher.publishEvent(
        eventType.durable()
            ? new AuditTrailEvent.Durable(entry)
            : new AuditTrailEvent.BestEffort(entry));
  }

  @Override
  public void record(AuditEntry entry) {
    auditLogPersistencePort.persist(entry);
  }

  public void detachUserFromAuditLogs(UUID userId) {
    auditLogPersistencePort.detachUserFromAuditLogs(userId);
  }

  private HttpServletRequest resolveCurrentRequest() {
    if (RequestContextHolder.getRequestAttributes()
        instanceof ServletRequestAttributes attributes) {
      return attributes.getRequest();
    }
    return null;
  }

  public String extractClientIp(HttpServletRequest request) {
    if (request == null) {
      return "";
    }

    String xForwardedFor = request.getHeader("X-Forwarded-For");
    if (xForwardedFor != null && !xForwardedFor.isBlank()) {
      String firstHop = xForwardedFor.split(",")[0].trim();
      if (!firstHop.isBlank()) {
        return firstHop;
      }
    }

    String xRealIp = request.getHeader("X-Real-IP");
    if (xRealIp != null && !xRealIp.isBlank()) {
      return xRealIp.trim();
    }

    return nullToEmpty(request.getRemoteAddr());
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private String safeDefault(String value, String defaultValue) {
    if (value == null || value.isBlank()) {
      return defaultValue;
    }
    return value.trim();
  }

  private String truncate(String value, int maxLength) {
    if (value == null || value.length() <= maxLength) {
      return value;
    }
    return value.substring(0, maxLength);
  }
}
