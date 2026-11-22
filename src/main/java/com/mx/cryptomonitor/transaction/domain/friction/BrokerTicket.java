package com.mx.cryptomonitor.transaction.domain.friction;

import java.math.BigDecimal;

/**
 * Datos de un comprobante de corretaje para calcular su fricción (ADR-0040 F5). Cada tipo usa sus
 * campos: GBM la cantidad y el precio (la comisión sale de la tasa); DriveWealth el principal y sus
 * cargos; el manual la comisión, el IVA y otros cargos capturados.
 *
 * @param reportedTotal total del comprobante para validar el cálculo; null = sin validar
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
    BigDecimal reportedTotal) {

  public static BrokerTicket gbmMexicanEquity(
      FrictionSide side, BigDecimal quantity, BigDecimal unitPrice, BigDecimal reportedTotal) {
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
        reportedTotal);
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
