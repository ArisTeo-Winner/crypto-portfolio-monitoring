package com.mx.cryptomonitor.shared.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Sobre común de los eventos de dominio (ADR-0057 D1). Un evento nunca lleva secretos (tokens,
 * códigos, contraseñas) ni datos personales directos: se guarda serializado en el outbox de
 * Modulith y puede salir a un broker.
 */
public interface DomainEvent {

  /** Único por hecho; los consumidores lo usan para descartar entregas repetidas. */
  UUID eventId();

  /** Un cambio incompatible crea una versión nueva; nunca se reinterpreta una existente. */
  int schemaVersion();

  /** Instante del hecho (UTC), no el de la entrega. */
  Instant occurredAt();
}
