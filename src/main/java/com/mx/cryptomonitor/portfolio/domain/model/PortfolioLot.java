package com.mx.cryptomonitor.portfolio.domain.model;

import java.math.BigDecimal;

/**
 * Un lote abierto. {@code totalCost} es lo que se pagó por él, comisiones incluidas (ADR-0045 D3);
 * {@code unitCost} es informativo. El costo de una venta sale de {@code totalCost}, no de {@code
 * unitCost × cantidad}, para que la suma de los lotes vendidos dé el pagado al centavo.
 */
public record PortfolioLot(BigDecimal quantity, BigDecimal unitCost, BigDecimal totalCost) {

  /** Compat: lote sin costo total; lo toma como cantidad × costo unitario. */
  public PortfolioLot(BigDecimal quantity, BigDecimal unitCost) {
    this(quantity, unitCost, quantity.multiply(unitCost));
  }
}
