package com.mx.cryptomonitor.unit.transaction.domain.friction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.transaction.domain.friction.BrokerTicket;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionCalculators;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionSide;
import com.mx.cryptomonitor.transaction.domain.friction.GbmFrictionCalculator;
import com.mx.cryptomonitor.transaction.domain.friction.TicketKind;

/** GBM detrás del puerto de fricción (ADR-0040 F5): mismo resultado que sus métodos directos. */
class FrictionCalculatorPortTest {

  private final GbmFrictionCalculator gbm = new GbmFrictionCalculator();
  private final FrictionCalculators port = new FrictionCalculators(List.of(gbm));

  @Test
  void gbmBmvTicketThroughThePortMatchesTheDirectCalculation() {
    assertThat(
            port.calculate(
                BrokerTicket.gbmMexicanEquity(
                    FrictionSide.BUY, new BigDecimal("10"), new BigDecimal("31562.38"), null)))
        .isEqualTo(
            gbm.mexicanEquity(
                FrictionSide.BUY, new BigDecimal("10"), new BigDecimal("31562.38"), null));
  }

  @Test
  void gbmTicketUsesThePrintedRateOfItsTier() {
    // ADR-0047 F0: 100 × 15.50 al 0.20 % = 3.10 de comisión, IVA 0.50, total 1,553.60.
    var atPrintedRate =
        port.calculate(
            BrokerTicket.gbmMexicanEquity(
                FrictionSide.BUY,
                new BigDecimal("100"),
                new BigDecimal("15.50"),
                new BigDecimal("0.0020"),
                new BigDecimal("1553.60")));

    assertThat(atPrintedRate.brokerCommission()).isEqualByComparingTo("3.10");
    assertThat(atPrintedRate.brokerIva()).isEqualByComparingTo("0.50");
    assertThat(atPrintedRate.reviewStatus())
        .isEqualTo(com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus.OK);

    // Con la tasa configurada (0.25 %) el mismo comprobante quedaba en revisión sin razón.
    var atConfiguredRate =
        port.calculate(
            BrokerTicket.gbmMexicanEquity(
                FrictionSide.BUY,
                new BigDecimal("100"),
                new BigDecimal("15.50"),
                new BigDecimal("1553.60")));
    assertThat(atConfiguredRate.reviewStatus())
        .isEqualTo(com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus.REQUIERE_REVISION);
  }

  @Test
  void driveWealthAndManualTicketsThroughThePortMatchTheDirectCalculation() {
    assertThat(
            port.calculate(
                BrokerTicket.driveWealth(
                    FrictionSide.SELL,
                    new BigDecimal("2"),
                    new BigDecimal("490.70"),
                    BigDecimal.ZERO,
                    new BigDecimal("0.03"),
                    null,
                    null)))
        .isEqualTo(
            gbm.driveWealth(
                FrictionSide.SELL,
                new BigDecimal("2"),
                new BigDecimal("490.70"),
                BigDecimal.ZERO,
                new BigDecimal("0.03"),
                null,
                null));
    assertThat(
            port.calculate(
                BrokerTicket.manual(
                    FrictionSide.BUY,
                    BigDecimal.ONE,
                    new BigDecimal("134"),
                    new BigDecimal("0.33"),
                    new BigDecimal("0.05"),
                    null,
                    null)))
        .isEqualTo(
            gbm.manual(
                FrictionSide.BUY,
                BigDecimal.ONE,
                new BigDecimal("134"),
                new BigDecimal("0.33"),
                new BigDecimal("0.05"),
                null,
                null));
  }

  @Test
  void aTicketNoCalculatorSupportsIsAnError() {
    FrictionCalculators empty = new FrictionCalculators(List.of());

    assertThat(empty.supports(TicketKind.MANUAL)).isFalse();
    assertThatThrownBy(
            () ->
                empty.calculate(
                    BrokerTicket.manual(
                        FrictionSide.BUY, BigDecimal.ONE, BigDecimal.ONE, null, null, null, null)))
        .isInstanceOf(IllegalStateException.class);
  }
}
