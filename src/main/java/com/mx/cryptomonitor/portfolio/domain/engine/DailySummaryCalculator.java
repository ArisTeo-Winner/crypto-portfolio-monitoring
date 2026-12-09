package com.mx.cryptomonitor.portfolio.domain.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * El cambio del día de una posición y su explicación (ADR-0046 D3, D4), sin E/S.
 *
 * <p>Todo se calcula primero en la moneda del listado y a precisión completa. Después se pasa a la
 * moneda base: el valor de ayer con el factor de ayer, lo demás con el de hoy, y la diferencia de
 * factores aplicada al valor de ayer es el efecto del tipo de cambio. Así la cascada es exacta:
 *
 * <pre>
 * valor ahora = valor ayer + compras − ventas + precio + operaciones − comisiones + intereses + tipo de cambio
 * </pre>
 *
 * <p>Redondeo (D6.2): cada importe se redondea a centavos y el componente principal (movimiento de
 * precio, o intereses en un bono) se obtiene por diferencia, para que los centavos visibles
 * cuadren. Lo que la fórmula no explica antes de redondear va a "otros".
 */
public final class DailySummaryCalculator {

  private static final int MONEY_SCALE = 2;
  // Por debajo de medio centavo es ruido de la aritmética, no un defecto.
  private static final BigDecimal UNEXPLAINED_TOLERANCE = new BigDecimal("0.005");

  /** Tipo de movimiento de cantidad dentro de la ventana del día. */
  public enum TradeKind {
    BUY,
    SELL,
    TRANSFER_IN,
    TRANSFER_OUT
  }

  /**
   * @param price precio de la operación, en los términos del día (ajustado por split)
   * @param settledCash efectivo de la operación (ADR-0045); en una transferencia se ignora
   */
  public record Trade(
      TradeKind kind, BigDecimal quantity, BigDecimal price, BigDecimal settledCash) {}

  /**
   * Datos de una posición en la moneda de su listado.
   *
   * @param accrualValued bono valuado por devengo: su cambio es "intereses devengados", no precio
   * @param factorPrevious de la moneda del listado a la base, en la fecha de referencia ("ayer")
   * @param factorCurrent de la moneda del listado a la base, ahora
   */
  public record PositionInput(
      BigDecimal quantityPrevious,
      BigDecimal pricePrevious,
      BigDecimal priceCurrent,
      List<Trade> trades,
      boolean accrualValued,
      BigDecimal factorPrevious,
      BigDecimal factorCurrent) {}

  /** Resultado en la moneda base, ya redondeado a centavos. */
  public record PositionResult(
      BigDecimal quantityPrevious,
      BigDecimal quantityCurrent,
      BigDecimal valuePrevious,
      BigDecimal valueCurrent,
      BigDecimal purchases,
      BigDecimal sales,
      BigDecimal priceMove,
      BigDecimal tradingResult,
      BigDecimal commissions,
      BigDecimal accruedInterest,
      BigDecimal fxEffect,
      BigDecimal other,
      BigDecimal dayChange,
      BigDecimal dayChangePercent,
      boolean unexplained) {}

  public PositionResult calculate(PositionInput in) {
    BigDecimal qtyPrev = orZero(in.quantityPrevious());
    BigDecimal pPrev = orZero(in.pricePrevious());
    BigDecimal pNow = orZero(in.priceCurrent());

    BigDecimal qtyNow = qtyPrev;
    BigDecimal purchases = BigDecimal.ZERO;
    BigDecimal sales = BigDecimal.ZERO;
    BigDecimal trading = BigDecimal.ZERO;
    BigDecimal commissions = BigDecimal.ZERO;
    for (Trade trade : in.trades()) {
      BigDecimal q = orZero(trade.quantity());
      BigDecimal gross = q.multiply(orZero(trade.price()));
      BigDecimal cash = orZero(trade.settledCash());
      switch (trade.kind()) {
        case BUY -> {
          qtyNow = qtyNow.add(q);
          purchases = purchases.add(cash);
          trading = trading.add(q.multiply(pNow).subtract(gross));
          // La comisión es lo que el efectivo pagó de más sobre el bruto: cuadra al centavo con el
          // comprobante aunque el bruto reportado difiera de cantidad × precio.
          commissions = commissions.add(cash.subtract(gross));
        }
        case SELL -> {
          qtyNow = qtyNow.subtract(q);
          sales = sales.add(cash);
          trading = trading.add(gross.subtract(q.multiply(pNow)));
          commissions = commissions.add(gross.subtract(cash));
        }
        case TRANSFER_IN -> {
          qtyNow = qtyNow.add(q);
          purchases = purchases.add(q.multiply(pNow));
        }
        case TRANSFER_OUT -> {
          qtyNow = qtyNow.subtract(q);
          sales = sales.add(q.multiply(pNow));
        }
      }
    }

    BigDecimal valuePrev = qtyPrev.multiply(pPrev);
    BigDecimal valueNow = qtyNow.max(BigDecimal.ZERO).multiply(pNow);
    BigDecimal marketMove = qtyPrev.multiply(pNow.subtract(pPrev));
    BigDecimal unexplainedNative =
        valueNow.subtract(
            valuePrev
                .add(purchases)
                .subtract(sales)
                .add(marketMove)
                .add(trading)
                .subtract(commissions));

    BigDecimal kPrev = orZero(in.factorPrevious());
    BigDecimal kNow = orZero(in.factorCurrent());
    BigDecimal valuePrevBase = money(valuePrev.multiply(kPrev));
    BigDecimal valueNowBase = money(valueNow.multiply(kNow));
    BigDecimal purchasesBase = money(purchases.multiply(kNow));
    BigDecimal salesBase = money(sales.multiply(kNow));
    BigDecimal tradingBase = money(trading.multiply(kNow));
    BigDecimal commissionsBase = money(commissions.multiply(kNow));
    BigDecimal fxBase = money(valuePrev.multiply(kNow.subtract(kPrev)));
    BigDecimal unexplainedBase = unexplainedNative.multiply(kNow);
    boolean unexplained = unexplainedBase.abs().compareTo(UNEXPLAINED_TOLERANCE) >= 0;
    BigDecimal otherBase = unexplained ? money(unexplainedBase) : zero();

    // Componente principal por diferencia: absorbe solo el redondeo de los demás.
    BigDecimal primary =
        valueNowBase
            .subtract(valuePrevBase)
            .subtract(purchasesBase)
            .add(salesBase)
            .subtract(tradingBase)
            .add(commissionsBase)
            .subtract(fxBase)
            .subtract(otherBase);
    BigDecimal priceMoveBase = in.accrualValued() ? zero() : primary;
    BigDecimal accruedBase = in.accrualValued() ? primary : zero();

    BigDecimal dayChange =
        valueNowBase.subtract(valuePrevBase).subtract(purchasesBase).add(salesBase);
    return new PositionResult(
        qtyPrev,
        qtyNow,
        valuePrevBase,
        valueNowBase,
        purchasesBase,
        salesBase,
        priceMoveBase,
        tradingBase,
        commissionsBase,
        accruedBase,
        fxBase,
        otherBase,
        dayChange,
        percent(dayChange, valuePrevBase.signum() > 0 ? valuePrevBase : purchasesBase),
        unexplained);
  }

  /**
   * @return {@code numerator / denominator × 100} a dos decimales; null si el denominador no es
   *     positivo
   */
  public static BigDecimal percent(BigDecimal numerator, BigDecimal denominator) {
    if (numerator == null || denominator == null || denominator.signum() <= 0) {
      return null;
    }
    return numerator
        .multiply(BigDecimal.valueOf(100))
        .divide(denominator, MONEY_SCALE, RoundingMode.HALF_UP);
  }

  private static BigDecimal money(BigDecimal value) {
    return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
  }

  private static BigDecimal zero() {
    return BigDecimal.ZERO.setScale(MONEY_SCALE);
  }

  private static BigDecimal orZero(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }
}
