package com.mx.cryptomonitor.unit.portfolio.domain.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.PositionInput;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.PositionResult;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.Trade;
import com.mx.cryptomonitor.portfolio.domain.engine.DailySummaryCalculator.TradeKind;

/** ADR-0046 D3, D4, D6.2. */
class DailySummaryCalculatorTest {

  private final DailySummaryCalculator calculator = new DailySummaryCalculator();

  @Test
  void ibkrAwkExampleIsAPurePriceMove() {
    PositionResult r = calculator.calculate(position("2000", "81.35", "80.80", List.of()));

    assertThat(r.valuePrevious()).isEqualByComparingTo("162700.00");
    assertThat(r.valueCurrent()).isEqualByComparingTo("161600.00");
    assertThat(r.priceMove()).isEqualByComparingTo("-1100.00");
    assertThat(r.dayChange()).isEqualByComparingTo("-1100.00");
    assertThat(r.dayChangePercent()).isEqualByComparingTo("-0.68");
  }

  @Test
  void mxnBaseSeparatesThePriceGainFromTheDollarEffect() {
    // ADR-0046 D3: 10 AAPL, 230.00 → 232.00 USD; dólar 18.50 → 18.40.
    PositionResult r =
        calculator.calculate(
            new PositionInput(
                new BigDecimal("10"),
                new BigDecimal("230.00"),
                new BigDecimal("232.00"),
                List.of(),
                false,
                new BigDecimal("18.50"),
                new BigDecimal("18.40")));

    assertThat(r.valuePrevious()).isEqualByComparingTo("42550.00");
    assertThat(r.priceMove()).isEqualByComparingTo("368.00");
    assertThat(r.fxEffect()).isEqualByComparingTo("-230.00");
    assertThat(r.valueCurrent()).isEqualByComparingTo("42688.00");
    assertThat(r.dayChange()).isEqualByComparingTo("138.00");
  }

  @Test
  void aBuyTodayIsOnlyTradingResultMinusCommission() {
    // 10 a 100 con 1.00 de comisión (efectivo 1,001.00); cierra en 103.
    PositionResult r =
        calculator.calculate(
            position(
                "0",
                null,
                "103",
                List.of(trade(TradeKind.BUY, "10", "100", "1001.00"))));

    assertThat(r.purchases()).isEqualByComparingTo("1001.00");
    assertThat(r.tradingResult()).isEqualByComparingTo("30.00");
    assertThat(r.commissions()).isEqualByComparingTo("1.00");
    assertThat(r.priceMove()).isEqualByComparingTo("0.00");
    assertThat(r.valueCurrent()).isEqualByComparingTo("1030.00");
    assertThat(r.dayChange()).isEqualByComparingTo("29.00");
    // Sin valor de ayer, el porcentaje es contra lo comprado.
    assertThat(r.dayChangePercent()).isEqualByComparingTo("2.90");
  }

  @Test
  void partialSaleOfYesterdaysSharesGainsAgainstYesterdaysClose() {
    // 10 al cierre de 50; hoy vende 4 a 55 (efectivo 219.00 tras 1.00 de comisión); cierra en 54.
    PositionResult r =
        calculator.calculate(
            position("10", "50", "54", List.of(trade(TradeKind.SELL, "4", "55", "219.00"))));

    assertThat(r.quantityCurrent()).isEqualByComparingTo("6");
    assertThat(r.priceMove()).isEqualByComparingTo("40.00"); // 10 × (54 − 50)
    assertThat(r.tradingResult()).isEqualByComparingTo("4.00"); // 4 × (55 − 54)
    assertThat(r.commissions()).isEqualByComparingTo("1.00");
    assertThat(r.sales()).isEqualByComparingTo("219.00");
    // Lo ganado con las 4 vendidas: 4 × (55 − 50) − 1 = 19; con las 6 restantes: 6 × 4 = 24.
    assertThat(r.dayChange()).isEqualByComparingTo("43.00");
    assertCascadeCloses(r);
  }

  @Test
  void receiptCashThatDiffersFromQuantityTimesPriceStillCloses() {
    // DriveWealth: 0.95368698 × 108.7988 = 103.75997…, principal 103.76, neto 104.01.
    PositionResult r =
        calculator.calculate(
            position(
                "0",
                null,
                "110",
                List.of(trade(TradeKind.BUY, "0.95368698", "108.7988", "104.01"))));

    assertThat(r.unexplained()).isFalse();
    assertThat(r.other()).isEqualByComparingTo("0.00");
    assertCascadeCloses(r);
  }

  @Test
  void aBondChangesByAccruedInterestNotByPrice() {
    PositionResult r =
        calculator.calculate(
            new PositionInput(
                new BigDecimal("100"),
                new BigDecimal("9.81234"),
                new BigDecimal("9.81456"),
                List.of(),
                true,
                BigDecimal.ONE,
                BigDecimal.ONE));

    assertThat(r.priceMove()).isEqualByComparingTo("0.00");
    // 100 × 0.00222 = 0.222, pero los valores redondeados son 981.23 y 981.46: se ve 0.23.
    assertThat(r.accruedInterest()).isEqualByComparingTo("0.23");
    assertCascadeCloses(r);
  }

  @Test
  void sellingMoreThanHeldIsFlaggedAsUnexplained() {
    PositionResult r =
        calculator.calculate(
            position("1", "10", "10", List.of(trade(TradeKind.SELL, "3", "10", "30.00"))));

    assertThat(r.unexplained()).isTrue();
    assertThat(r.other()).isNotEqualByComparingTo("0");
    assertCascadeCloses(r);
  }

  @Test
  void roundingIsAbsorbedByThePriceMoveSoVisibleCentsAddUp() {
    // Importes con fracciones de centavo en cada componente.
    PositionResult r =
        calculator.calculate(
            position(
                "3.333", "10.005", "10.017", List.of(trade(TradeKind.BUY, "1.111", "10.011", "11.13"))));

    assertCascadeCloses(r);
  }

  private static void assertCascadeCloses(PositionResult r) {
    BigDecimal cascade =
        r.valuePrevious()
            .add(r.purchases())
            .subtract(r.sales())
            .add(r.priceMove())
            .add(r.tradingResult())
            .subtract(r.commissions())
            .add(r.accruedInterest())
            .add(r.fxEffect())
            .add(r.other());
    assertThat(cascade).isEqualByComparingTo(r.valueCurrent());
    assertThat(r.dayChange())
        .isEqualByComparingTo(
            r.valueCurrent().subtract(r.valuePrevious()).subtract(r.purchases()).add(r.sales()));
  }

  private static PositionInput position(
      String quantity, String previous, String current, List<Trade> trades) {
    return new PositionInput(
        new BigDecimal(quantity),
        previous == null ? null : new BigDecimal(previous),
        new BigDecimal(current),
        trades,
        false,
        BigDecimal.ONE,
        BigDecimal.ONE);
  }

  private static Trade trade(TradeKind kind, String quantity, String price, String cash) {
    return new Trade(kind, new BigDecimal(quantity), new BigDecimal(price), new BigDecimal(cash));
  }
}
