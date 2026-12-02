package com.mx.cryptomonitor.transaction.application.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Operación a cotizar con la tarifa publicada (ADR-0047 D6).
 *
 * @param plan null = el único plan del broker para residentes de México
 * @param tradeDate null = hoy
 */
public record FeeQuoteQuery(
    String broker,
    String plan,
    String market,
    String instrument,
    String side,
    String liquidityRole,
    BigDecimal quantity,
    BigDecimal unitPrice,
    LocalDate tradeDate) {}
