package com.mx.cryptomonitor.ratebook.infrastructure.outbound.audit;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.ratebook.application.port.out.RatebookAuditPort;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;

import lombok.RequiredArgsConstructor;

/**
 * Lleva la auditoría del tarifario a la bitácora común (ADR-0039), igual que el calendario. Es la
 * única costura con el módulo {@code user}: {@code AuditLogService} captura IP y User-Agent en el
 * hilo de la petición y publica {@code AuditTrailEvent.Durable} por el outbox.
 */
@Component
@RequiredArgsConstructor
public class RatebookAuditAdapter implements RatebookAuditPort {

  private final AuditLogService auditLogService;

  @Override
  public void record(Action action, UUID actorId, String description) {
    auditLogService.log(eventOf(action), description, actorId);
  }

  private static AuditEventType eventOf(Action action) {
    return switch (action) {
      case DRAFT_CREATED -> AuditEventType.RATEBOOK_DRAFT_CREATED;
      case DRAFT_UPDATED -> AuditEventType.RATEBOOK_DRAFT_UPDATED;
      case DRAFT_DISCARDED -> AuditEventType.RATEBOOK_DRAFT_DISCARDED;
      case PUBLISHED -> AuditEventType.RATEBOOK_PUBLISHED;
      case WITHDRAWN -> AuditEventType.RATEBOOK_WITHDRAWN;
      case ACTION_FAILED -> AuditEventType.RATEBOOK_ACTION_FAILED;
    };
  }
}
