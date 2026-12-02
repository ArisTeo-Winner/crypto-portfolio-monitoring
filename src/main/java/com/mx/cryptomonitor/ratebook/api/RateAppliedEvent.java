package com.mx.cryptomonitor.ratebook.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Hecho: un consumidor aplicó una regla del tarifario y la selló (ADR-0047 D0, D6). Lo publican
 * {@code transaction} y {@code tax} dentro de la transacción que guarda el sello; {@code ratebook}
 * lo escucha para su conteo de uso (impacto de la vista previa). Entrega al menos una vez: el
 * receptor deduplica por {@link #eventId()}.
 *
 * @param ruleKey llave estable de la regla aplicada (ver {@code RateQueryPort} y sus vistas)
 * @param appliedOn fecha a la que se aplicó: la de la operación, la del pago o el 1 de enero del año
 *     fiscal
 */
public record RateAppliedEvent(
    UUID eventId,
    Instant occurredAt,
    int schemaVersion,
    UUID publicationId,
    String ruleKey,
    LocalDate appliedOn) {

  public static final int CURRENT_SCHEMA_VERSION = 1;

  public String orderingKey() {
    return publicationId.toString();
  }
}
