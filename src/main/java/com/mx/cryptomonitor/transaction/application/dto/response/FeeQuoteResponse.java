package com.mx.cryptomonitor.transaction.application.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Comisión e IVA propuestos para una operación (ADR-0047 D6), en la moneda de la tarifa.
 *
 * @param available false si no hay tarifa publicada o falta elegir el plan ({@code reason})
 * @param reason {@code NO_PUBLISHED_SCHEDULE} o {@code PLAN_REQUIRED}; null si hay propuesta
 * @param iva null si la tarifa lleva IVA y no hay regla fiscal publicada
 * @param tierMetric escalón calculado con las operaciones registradas del usuario
 * @param complete false si hay cargos que el sistema no estima (de bolsa o regulatorios de
 *     terceros) o falta el IVA: el formulario debe pedirlos
 * @param warnings códigos de aviso del evaluador
 */
public record FeeQuoteResponse(
    boolean available,
    String reason,
    String broker,
    String plan,
    String market,
    String currency,
    LocalDate tradeDate,
    BigDecimal grossAmount,
    BigDecimal commission,
    BigDecimal iva,
    BigDecimal otherFees,
    BigDecimal commissionRate,
    BigDecimal ivaRate,
    BigDecimal tierMetric,
    UUID feePublicationId,
    Integer feeVersion,
    boolean complete,
    List<String> warnings) {

  public static FeeQuoteResponse unavailable(
      String reason, String broker, String market, LocalDate tradeDate) {
    return new FeeQuoteResponse(
        false, reason, broker, null, market, null, tradeDate, null, null, null, null, null, null,
        null, null, null, false, List.of());
  }
}
