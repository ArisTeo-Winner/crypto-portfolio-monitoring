package com.mx.cryptomonitor.user.infrastructure.outbound.audit;

import java.time.ZoneOffset;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.shared.event.AuditEntry;
import com.mx.cryptomonitor.user.application.port.out.AuditLogPersistencePort;
import com.mx.cryptomonitor.user.domain.repository.AuditLogRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class AuditLogPersistenceAdapter implements AuditLogPersistencePort {

  private static final Logger logger = LoggerFactory.getLogger(AuditLogPersistenceAdapter.class);

  // ADR-0039: una sola sentencia. La subconsulta de users evita un SELECT previo y deja user_id en
  // NULL si la cuenta ya no existe (la FK sigue hasta F2). NOT EXISTS hace idempotente el reenvío
  // sin lanzar una violación de PK, que en PostgreSQL abortaría la transacción en la que el outbox
  // marca la publicación como completada.
  private static final String INSERT_ONCE =
      """
      INSERT INTO audit_logs
        (log_id, user_id, event_type, description, ip_address, user_agent, event_timestamp)
      SELECT CAST(:logId AS UUID),
             (SELECT u.id FROM users u WHERE u.id = CAST(:actorId AS UUID)),
             :eventType, :description, :ipAddress, :userAgent, :occurredAt
      WHERE NOT EXISTS (SELECT 1 FROM audit_logs a WHERE a.log_id = CAST(:logId AS UUID))
      """;

  private final NamedParameterJdbcTemplate jdbcTemplate;
  private final AuditLogRepository auditLogRepository;

  @Override
  @Transactional
  public void persist(AuditEntry entry) {
    jdbcTemplate.update(
        INSERT_ONCE,
        new MapSqlParameterSource()
            .addValue("logId", entry.eventId())
            .addValue("actorId", entry.actorId())
            .addValue("eventType", entry.eventType())
            .addValue("description", entry.description())
            .addValue("ipAddress", entry.ipAddress())
            .addValue("userAgent", entry.userAgent())
            .addValue("occurredAt", entry.occurredAt().atOffset(ZoneOffset.UTC)));
  }

  @Override
  @Transactional
  public void detachUserFromAuditLogs(UUID userId) {
    if (userId == null) {
      return;
    }
    try {
      auditLogRepository.detachUserFromLogs(userId);
    } catch (Exception ex) {
      logger.warn("Audit log detach failed for userId={}", userId, ex);
    }
  }
}
