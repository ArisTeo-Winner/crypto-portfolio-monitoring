package com.mx.cryptomonitor.portfolio.domain.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class AcbEngine {

  private static final int COST_SCALE = 8;
  private static final int MONEY_SCALE = 2;

  private BigDecimal quantity = BigDecimal.ZERO;
  private BigDecimal openCostBasis = BigDecimal.ZERO;

  public void buy(BigDecimal buyQuantity, BigDecimal unitCost, BigDecimal fee) {
    BigDecimal normalizedQuantity = amount(buyQuantity);
    if (normalizedQuantity.compareTo(BigDecimal.ZERO) <= 0) {
      return;
    }
    quantity = quantity.add(normalizedQuantity);
    openCostBasis =
        openCostBasis.add(normalizedQuantity.multiply(amount(unitCost))).add(amount(fee));
  }

  public BigDecimal sell(BigDecimal sellQuantity, BigDecimal sellPrice, BigDecimal fee) {
    BigDecimal consumed = min(amount(sellQuantity), quantity);
    BigDecimal averageCost = averageCost();
    BigDecimal realized =
        consumed
            .multiply(amount(sellPrice))
            .subtract(consumed.multiply(averageCost))
            .subtract(amount(fee));
    quantity = quantity.subtract(consumed);
    openCostBasis = clampToZero(openCostBasis.subtract(consumed.multiply(averageCost)));
    if (quantity.compareTo(BigDecimal.ZERO) == 0) {
      openCostBasis = BigDecimal.ZERO;
    }
    return realized.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
  }

  /** Compra por el efectivo que salió, comisiones incluidas (ADR-0045 D3). */
  public void buyWithCost(BigDecimal buyQuantity, BigDecimal totalCost) {
    BigDecimal normalizedQuantity = amount(buyQuantity);
    if (normalizedQuantity.compareTo(BigDecimal.ZERO) <= 0) {
      return;
    }
    quantity = quantity.add(normalizedQuantity);
    openCostBasis = openCostBasis.add(amount(totalCost));
  }

  /**
   * Venta por el efectivo que entró, ya neto de comisiones (ADR-0045 D3). Si se vende más de lo que
   * hay, solo la parte que existía genera ganancia, con su proporción de lo recibido.
   *
   * @return ganancia realizada, a centavos
   */
  public BigDecimal sellWithProceeds(BigDecimal sellQuantity, BigDecimal netProceeds) {
    BigDecimal requested = amount(sellQuantity);
    BigDecimal consumed = min(requested, quantity);
    if (consumed.compareTo(BigDecimal.ZERO) <= 0) {
      return BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
    BigDecimal proceeds = amount(netProceeds);
    if (consumed.compareTo(requested) < 0) {
      proceeds = proceeds.multiply(consumed).divide(requested, COST_SCALE, RoundingMode.HALF_UP);
    }
    // Costo de lo vendido en proporción exacta del acumulado: vender todo descuenta todo lo pagado.
    BigDecimal consumedCost =
        consumed.compareTo(quantity) == 0
            ? openCostBasis
            : openCostBasis.multiply(consumed).divide(quantity, 16, RoundingMode.HALF_UP);
    BigDecimal realized = proceeds.subtract(consumedCost);
    quantity = quantity.subtract(consumed);
    openCostBasis = clampToZero(openCostBasis.subtract(consumedCost));
    if (quantity.compareTo(BigDecimal.ZERO) == 0) {
      openCostBasis = BigDecimal.ZERO;
    }
    return realized.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
  }

  public BigDecimal averageCost() {
    if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
      return BigDecimal.ZERO;
    }
    return openCostBasis.divide(quantity, COST_SCALE, RoundingMode.HALF_UP);
  }

  public BigDecimal holdings() {
    return quantity;
  }

  public BigDecimal openCostBasis() {
    return openCostBasis;
  }

  private BigDecimal min(BigDecimal left, BigDecimal right) {
    return left.compareTo(right) <= 0 ? left : right;
  }

  private BigDecimal amount(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }

  private BigDecimal clampToZero(BigDecimal value) {
    return value.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : value;
  }
}
