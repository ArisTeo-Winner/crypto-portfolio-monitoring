package com.mx.cryptomonitor.shared.event;

/**
 * ADR-0039: evento que lleva una {@link AuditEntry} a la bitácora, con dos niveles de garantía.
 *
 * <p>Son dos tipos distintos (y no un campo) porque el Event Publication Registry decide qué
 * persistir según el tipo del listener: si un único tipo filtrara por condición, la publicación
 * quedaría guardada pero nunca completada.
 */
public sealed interface AuditTrailEvent {

  AuditEntry entry();

  /**
   * Éxito que cambió estado: se guarda en el outbox dentro de la transacción del negocio y se
   * escribe después del commit. Si el negocio hace rollback, desaparece con él; si la app se cae
   * antes de escribirlo, se reenvía al arrancar.
   */
  record Durable(AuditEntry entry) implements AuditTrailEvent {}

  /**
   * Fallo o evento de alto volumen y poco valor individual: no hay transacción que confirmar (o el
   * negocio hizo rollback), así que se escribe en memoria, con contrapresión pero sin outbox.
   */
  record BestEffort(AuditEntry entry) implements AuditTrailEvent {}
}
