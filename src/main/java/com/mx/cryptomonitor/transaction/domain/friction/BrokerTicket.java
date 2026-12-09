package com.mx.cryptomonitor.transaction.domain.friction;

import java.math.BigDecimal;

/**
 * Datos de un comprobante de corretaje para calcular su fricción (ADR-0040 F5). Cada tipo usa sus
 * campos: GBM la cantidad y el precio (la comisión sale de la tasa); DriveWealth el principal y sus
 * cargos; el manual la comisión, el IVA y otros cargos capturados.
 *
 * @param reportedTotal total del comprobante para validar el cálculo; null = sin validar
 * @param commissionRate tasa de comisión impresa en el comprobante, como fracción (0.0025 = 0.25
 *     %); null = la tasa configurada. GBM cobra por escalones según lo operado (ADR-0047 F0): la
 *     del comprobante es la que de verdad se cobró
 */
public record BrokerTicket(
    TicketKind kind,
    FrictionSide side,
    BigDecimal quantity,
    BigDecimal unitPrice,
    BigDecimal principalAmount,
    BigDecimal commission,
    BigDecimal iva,
    BigDecimal transactionFee,
    BigDecimal otherFees,
    BigDecimal reportedTotal,
    BigDecimal commissionRate) {

  /** Compat: sin tasa del comprobante. */
  public BrokerTicket(
      TicketKind kind,
      FrictionSide side,
      BigDecimal quantity,
      BigDecimal unitPrice,
      BigDecimal principalAmount,
      BigDecimal commission,
      BigDecimal iva,
      BigDecimal transactionFee,
      BigDecimal otherFees,
      BigDecimal reportedTotal) {
    this(
        kind,
        side,
        quantity,
        unitPrice,
        principalAmount,
        commission,
        iva,
        transactionFee,
        otherFees,
        reportedTotal,
        null);
  }

  public static BrokerTicket gbmMexicanEquity(
      FrictionSide side, BigDecimal quantity, BigDecimal unitPrice, BigDecimal reportedTotal) {
    return gbmMexicanEquity(side, quantity, unitPrice, null, reportedTotal);
  }

  /**
   * @param commissionRate tasa impresa en el comprobante (fracción); null = la configurada
   */
  public static BrokerTicket gbmMexicanEquity(
      FrictionSide side,
      BigDecimal quantity,
      BigDecimal unitPrice,
      BigDecimal commissionRate,
      BigDecimal reportedTotal) {
    return new BrokerTicket(
        TicketKind.GBM_MX_EQUITY,
        side,
        quantity,
        unitPrice,
        null,
        null,
        null,
        null,
        null,
        reportedTotal,
        commissionRate);
  }

  public static BrokerTicket driveWealth(
      FrictionSide side,
      BigDecimal quantity,
      BigDecimal principalAmount,
      BigDecimal commission,
      BigDecimal transactionFee,
      BigDecimal otherFees,
      BigDecimal reportedNet) {
    return new BrokerTicket(
        TicketKind.DRIVEWEALTH,
        side,
        quantity,
        null,
        principalAmount,
        commission,
        null,
        transactionFee,
        otherFees,
        reportedNet);
  }

  public static BrokerTicket manual(
      FrictionSide side,
      BigDecimal quantity,
      BigDecimal unitPrice,
      BigDecimal commission,
      BigDecimal iva,
      BigDecimal otherFees,
      BigDecimal reportedTotal) {
    return new BrokerTicket(
        TicketKind.MANUAL,
        side,
        quantity,
        unitPrice,
        null,
        commission,
        iva,
        null,
        otherFees,
        reportedTotal);
  }
}
