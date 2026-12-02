package com.mx.cryptomonitor.portfolio.domain.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioLot;

public class FifoEngine {

  private static final int COST_SCALE = 8;
  private static final int MONEY_SCALE = 2;
  // Proporción del costo de un lote vendido en parte; sobra precisión para que el redondeo final a
  // centavos no dependa de ella.
  private static final int PRORATE_SCALE = 16;

  private final Deque<PortfolioLot> lots = new ArrayDeque<>();

  /** Compra a precio unitario, sin comisión en el costo (camino anterior a ADR-0045). */
  public void buy(BigDecimal quantity, BigDecimal unitCost) {
    BigDecimal normalizedQuantity = amount(quantity);
    if (normalizedQuantity.compareTo(BigDecimal.ZERO) <= 0) {
      return;
    }
    lots.addLast(new PortfolioLot(normalizedQuantity, amount(unitCost)));
  }

  /**
   * Compra por el efectivo que salió, comisiones incluidas (ADR-0045 D3). Así lo hace IBKR: la
   * comisión de la compra es parte del costo del lote.
   */
  public void buyWithCost(BigDecimal quantity, BigDecimal totalCost) {
    BigDecimal normalizedQuantity = amount(quantity);
    if (normalizedQuantity.compareTo(BigDecimal.ZERO) <= 0) {
      return;
    }
    BigDecimal cost = amount(totalCost);
    lots.addLast(
        new PortfolioLot(
            normalizedQuantity,
            cost.divide(normalizedQuantity, COST_SCALE, RoundingMode.HALF_UP),
            cost));
  }

  /** Venta a precio unitario menos comisión (camino anterior a ADR-0045). */
  public BigDecimal sell(BigDecimal quantity, BigDecimal sellPrice, BigDecimal fee) {
    BigDecimal proceeds = amount(quantity).multiply(amount(sellPrice)).subtract(amount(fee));
    return sellWithProceeds(quantity, proceeds);
  }

  /**
   * Venta por el efectivo que entró, ya neto de comisiones (ADR-0045 D3). Consume los lotes más
   * antiguos primero.
   *
   * @return ganancia realizada, a centavos
   */
  public BigDecimal sellWithProceeds(BigDecimal quantity, BigDecimal netProceeds) {
    BigDecimal remaining = amount(quantity);
    BigDecimal costBasis = BigDecimal.ZERO;

    while (remaining.compareTo(BigDecimal.ZERO) > 0 && !lots.isEmpty()) {
      PortfolioLot lot = lots.removeFirst();
      BigDecimal consumed = min(remaining, lot.quantity());
      remaining = remaining.subtract(consumed);

      BigDecimal leftover = lot.quantity().subtract(consumed);
      if (leftover.compareTo(BigDecimal.ZERO) > 0) {
        BigDecimal consumedCost =
            lot.totalCost()
                .multiply(consumed)
                .divide(lot.quantity(), PRORATE_SCALE, RoundingMode.HALF_UP);
        costBasis = costBasis.add(consumedCost);
        lots.addFirst(
            new PortfolioLot(leftover, lot.unitCost(), lot.totalCost().subtract(consumedCost)));
      } else {
        costBasis = costBasis.add(lot.totalCost());
      }
    }

    return scaleMoney(amount(netProceeds).subtract(costBasis));
  }

  public BigDecimal holdings() {
    return lots.stream().map(PortfolioLot::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  public BigDecimal openCostBasis() {
    return lots.stream()
        .map(PortfolioLot::totalCost)
        .reduce(BigDecimal.ZERO, BigDecimal::add)
        .setScale(COST_SCALE, RoundingMode.HALF_UP);
  }

  public List<PortfolioLot> lots() {
    return new ArrayList<>(lots);
  }

  private BigDecimal min(BigDecimal left, BigDecimal right) {
    return left.compareTo(right) <= 0 ? left : right;
  }

  private BigDecimal amount(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }

  private BigDecimal scaleMoney(BigDecimal value) {
    return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
  }
}
