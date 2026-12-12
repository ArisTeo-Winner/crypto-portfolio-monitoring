package com.mx.cryptomonitor.transaction.application.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Ingreso por dividendo que el usuario YA recibio (ADR-0029 / ADR-0052 FDR-07). Contrato propio de
 * "Mis Dividendos".
 */
public record UserDividendResponse(
    String symbol,
    String assetName,
    String logoUrl,
    LocalDate exDate,
    OffsetDateTime paymentDate,
    BigDecimal shares,
    BigDecimal amountPerShare,
    BigDecimal grossAmount,
    BigDecimal taxWithheld,
    BigDecimal netAmount,
    String type,
    String currency,
    UUID portfolioId) {

  /** Compat: sin portfolioId (tests previos a ADR-0052). */
  public UserDividendResponse(
      String symbol,
      String assetName,
      String logoUrl,
      LocalDate exDate,
      OffsetDateTime paymentDate,
      BigDecimal shares,
      BigDecimal amountPerShare,
      BigDecimal grossAmount,
      BigDecimal taxWithheld,
      BigDecimal netAmount,
      String type,
      String currency) {
    this(
        symbol,
        assetName,
        logoUrl,
        exDate,
        paymentDate,
        shares,
        amountPerShare,
        grossAmount,
        taxWithheld,
        netAmount,
        type,
        currency,
        null);
  }
}
