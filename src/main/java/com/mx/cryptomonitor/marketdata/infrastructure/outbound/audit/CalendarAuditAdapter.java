package com.mx.cryptomonitor.marketdata.infrastructure.outbound.audit;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;

import lombok.RequiredArgsConstructor;

/** Lleva la auditoría del calendario al registro común (ADR-0039), igual que las transacciones. */
@Component
@RequiredArgsConstructor
public class CalendarAuditAdapter implements CalendarAuditPort {

  private final AuditLogService auditLogService;

  @Override
  public void record(Action action, UUID actorId, String description) {
    auditLogService.log(eventOf(action), description, actorId);
  }

  private static AuditEventType eventOf(Action action) {
    return switch (action) {
      case DRAFT_CREATED -> AuditEventType.MARKET_CALENDAR_DRAFT_CREATED;
      case DRAFT_UPDATED -> AuditEventType.MARKET_CALENDAR_DRAFT_UPDATED;
      case DRAFT_DISCARDED -> AuditEventType.MARKET_CALENDAR_DRAFT_DISCARDED;
      case PUBLISHED -> AuditEventType.MARKET_CALENDAR_PUBLISHED;
      case WITHDRAWN -> AuditEventType.MARKET_CALENDAR_WITHDRAWN;
      case OVERRIDE_CREATED -> AuditEventType.MARKET_CALENDAR_OVERRIDE_CREATED;
      case OVERRIDE_REVOKED -> AuditEventType.MARKET_CALENDAR_OVERRIDE_REVOKED;
      case ACTION_FAILED -> AuditEventType.MARKET_CALENDAR_ACTION_FAILED;
    };
  }
}
