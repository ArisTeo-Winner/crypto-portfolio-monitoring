package com.mx.cryptomonitor.shared.event;

import java.time.Instant;
import java.util.UUID;

/**
 * ADR-0039: foto inmutable de un hecho auditable, tomada en el hilo de la petición.
 *
 * <p>Todo el contexto (hora, IP, User-Agent, correlación) se captura al publicar porque el listener
 * corre en otro hilo, donde ya no hay request ni MDC. Viaja serializado en el outbox de Modulith,
 * así que cambiar su forma exige subir {@link #schemaVersion()} y seguir leyendo la versión
 * anterior mientras queden publicaciones pendientes.
 *
 * @param eventId identificador del hecho; se usa como {@code log_id} para que un reenvío tras una
 *     caída no duplique la fila
 * @param occurredAt momento del hecho, no de la escritura
 * @param eventType nombre del tipo de evento de auditoría (restringido por el CHECK de la tabla)
 */
public record AuditEntry(
    int schemaVersion,
    UUID eventId,
    Instant occurredAt,
    UUID actorId,
    String eventType,
    AuditOutcome outcome,
    String description,
    String ipAddress,
    String userAgent,
    String traceId,
    String requestId) {

  public static final int CURRENT_SCHEMA_VERSION = 1;
}
