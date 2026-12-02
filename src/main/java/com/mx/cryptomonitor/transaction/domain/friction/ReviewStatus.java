package com.mx.cryptomonitor.transaction.domain.friction;

/**
 * Si nuestro modelo de comisión reproduce el neto del comprobante (ADR-0003).
 *
 * <p>Desde ADR-0045 D5 es informativo: el costo sale del neto del comprobante, así que {@link
 * #REQUIERE_REVISION} ya no significa "el costo puede estar mal", sino que la comisión calculada se
 * separa de la del broker por más de la tolerancia. Sirve para detectar cambios de tarifa.
 */
public enum ReviewStatus {
  OK,
  REQUIERE_REVISION
}
