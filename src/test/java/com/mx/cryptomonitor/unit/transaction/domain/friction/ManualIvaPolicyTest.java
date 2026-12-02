package com.mx.cryptomonitor.unit.transaction.domain.friction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException;
import com.mx.cryptomonitor.transaction.domain.friction.ManualIvaPolicy;
import com.mx.cryptomonitor.transaction.domain.friction.ReviewReason;
import com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;

/** ADR-0005 rev. 2026-11-29: reglas del IVA capturado a mano. */
class ManualIvaPolicyTest {

  @Test
  void gbmReceiptIvaIsWithinTheCap() {
    // BIMBOA: comisión 2.21, IVA 0.35 (16 % de la comisión sin truncar, 2.21925).
    assertThatCode(() -> ManualIvaPolicy.validate(bd("2.21"), bd("0.35")))
        .doesNotThrowAnyException();
    assertThat(ManualIvaPolicy.maxIvaFor(bd("2.21"))).isEqualByComparingTo("0.36");
  }

  @Test
  void ivaAboveSixteenPercentOfTheCommissionIsRejected() {
    // El caso de WETO: comisión 0.10 con IVA de 7.00.
    assertThatThrownBy(() -> ManualIvaPolicy.validate(bd("0.10"), bd("7.00")))
        .isInstanceOf(InvalidTransactionException.class)
        .hasMessageContaining("16%")
        .hasMessageContaining("0.03");
  }

  @Test
  void ivaWithoutCommissionIsRejected() {
    assertThatThrownBy(() -> ManualIvaPolicy.validate(BigDecimal.ZERO, bd("0.35")))
        .isInstanceOf(InvalidTransactionException.class)
        .hasMessageContaining("comision");
    assertThatThrownBy(() -> ManualIvaPolicy.validate(null, bd("0.35")))
        .isInstanceOf(InvalidTransactionException.class);
  }

  @Test
  void borderZoneRateAndNoIvaAreAccepted() {
    // Franja fronteriza: 8 %, por debajo del tope.
    assertThatCode(() -> ManualIvaPolicy.validate(bd("10.00"), bd("0.80")))
        .doesNotThrowAnyException();
    assertThatCode(() -> ManualIvaPolicy.validate(bd("0.10"), BigDecimal.ZERO))
        .doesNotThrowAnyException();
    assertThatCode(() -> ManualIvaPolicy.validate(null, null)).doesNotThrowAnyException();
  }

  @Test
  void ivaOnADollarTradeIsAcceptedButFlagged() {
    Transaction weto = trade("USD", "0.10", "0.01");

    weto.flagIvaOutsideMexico();

    assertThat(weto.getReviewStatus()).isEqualTo(ReviewStatus.REQUIERE_REVISION);
    assertThat(weto.getReviewReason()).isEqualTo(ReviewReason.IVA_OUTSIDE_MX);
  }

  @Test
  void ivaOnAPesoTradeIsNotFlagged() {
    Transaction bimboa = trade("MXN", "2.21", "0.35");

    bimboa.flagIvaOutsideMexico();

    assertThat(bimboa.getReviewStatus()).isEqualTo(ReviewStatus.OK);
    assertThat(bimboa.getReviewReason()).isNull();
  }

  @Test
  void removingTheIvaClearsTheFlag() {
    Transaction weto = trade("USD", "0.10", "0.01");
    weto.flagIvaOutsideMexico();

    weto.setBrokerIva(BigDecimal.ZERO);
    weto.flagIvaOutsideMexico();

    assertThat(weto.getReviewStatus()).isEqualTo(ReviewStatus.OK);
    assertThat(weto.getReviewReason()).isNull();
  }

  @Test
  void theCapFollowsThePublishedRateOfTheOperationDate() {
    // ADR-0047 F2: con una tasa publicada de 8 % (franja fronteriza, ejemplo), 16 % ya no cabe.
    assertThatThrownBy(() -> ManualIvaPolicy.validate(bd("10.00"), bd("1.60"), bd("0.08")))
        .isInstanceOf(InvalidTransactionException.class)
        .hasMessageContaining("8%");
    assertThatCode(() -> ManualIvaPolicy.validate(bd("10.00"), bd("0.80"), bd("0.08")))
        .doesNotThrowAnyException();
  }

  @Test
  void withoutAPublishedRateTheLegalCapApplies() {
    assertThatCode(() -> ManualIvaPolicy.validate(bd("10.00"), bd("1.60"), null))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> ManualIvaPolicy.validate(bd("10.00"), bd("1.62"), null))
        .hasMessageContaining("16%");
  }

  private static Transaction trade(String currency, String commission, String iva) {
    return Transaction.builder()
        .transactionType("BUY")
        .currency(currency)
        .brokerCommission(bd(commission))
        .brokerIva(bd(iva))
        .reviewStatus(ReviewStatus.OK)
        .build();
  }

  private static BigDecimal bd(String value) {
    return new BigDecimal(value);
  }
}
