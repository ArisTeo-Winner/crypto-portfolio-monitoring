package com.mx.cryptomonitor.unit.portfolio.domain.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.portfolio.domain.engine.AcbEngine;
import com.mx.cryptomonitor.portfolio.domain.engine.FifoEngine;

/** ADR-0045 D3 y D10: los motores reciben efectivo, comisiones incluidas. */
class SettledCashEnginesTest {

  @Test
  void fifoPartialSaleAfterTwoBuysMatchesTheBrokerLotByLot() {
    FifoEngine engine = new FifoEngine();
    engine.buyWithCost(new BigDecimal("10"), new BigDecimal("1005.00")); // 10 × 100 + 5
    engine.buyWithCost(new BigDecimal("10"), new BigDecimal("1102.00")); // 10 × 110 + 2

    BigDecimal realized = engine.sellWithProceeds(new BigDecimal("15"), new BigDecimal("1645.00"));

    // Costo: lote 1 completo (1,005) + mitad del lote 2 (551) = 1,556
    assertThat(realized).isEqualByComparingTo("89.00");
    assertThat(engine.holdings()).isEqualByComparingTo("5");
    assertThat(engine.openCostBasis()).isEqualByComparingTo("551.00");
  }

  @Test
  void averageCostOnTheSameTradesGivesADifferentRealizedGain() {
    AcbEngine engine = new AcbEngine();
    engine.buyWithCost(new BigDecimal("10"), new BigDecimal("1005.00"));
    engine.buyWithCost(new BigDecimal("10"), new BigDecimal("1102.00"));

    BigDecimal realized = engine.sellWithProceeds(new BigDecimal("15"), new BigDecimal("1645.00"));

    // Costo promedio: 2,107 × 15 / 20 = 1,580.25
    assertThat(realized).isEqualByComparingTo("64.75");
    assertThat(engine.openCostBasis()).isEqualByComparingTo("526.75");
  }

  @Test
  void sellingEverythingReleasesExactlyWhatWasPaid() {
    AcbEngine engine = new AcbEngine();
    engine.buyWithCost(new BigDecimal("3"), new BigDecimal("100.00"));

    BigDecimal realized = engine.sellWithProceeds(new BigDecimal("3"), new BigDecimal("100.00"));

    assertThat(realized).isEqualByComparingTo("0.00");
    assertThat(engine.openCostBasis()).isEqualByComparingTo("0");
  }

  @Test
  void aSplitOnlyChangesTheQuantityNotTheCost() {
    FifoEngine engine = new FifoEngine();
    // 10 títulos comprados por 1,000 que un split 2:1 convierte en 20: el costo no se toca.
    engine.buyWithCost(new BigDecimal("20"), new BigDecimal("1000.00"));

    BigDecimal realized = engine.sellWithProceeds(new BigDecimal("20"), new BigDecimal("1200.00"));

    assertThat(realized).isEqualByComparingTo("200.00");
  }
}
