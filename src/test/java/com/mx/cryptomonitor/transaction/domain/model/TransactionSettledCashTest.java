package com.mx.cryptomonitor.transaction.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** ADR-0045 D2, D4, D6: la regla única del efectivo de una operación. */
class TransactionSettledCashTest {

  @Test
  void buyWithoutSettledAmountKeepsTheDerivedPath() {
    Transaction weto = trade("BUY", "377.13248", "0.11", "0.10");

    assertThat(weto.getTotalValue()).isEqualByComparingTo("41.4845728");
    assertThat(weto.settledCash()).isEqualByComparingTo("41.5845728");
  }

  @Test
  void buyWithSettledAmountCostsExactlyTheReceiptTotal() {
    Transaction weto = trade("BUY", "377.13248", "0.11", "0.10");

    weto.applySettlement(new BigDecimal("41.58"), null, SettledAmountSource.USER_ENTERED, null);

    assertThat(weto.settledCash()).isEqualByComparingTo("41.58");
    // bruto ± fee = neto exacto
    assertThat(weto.getFee()).isEqualByComparingTo("0.0954272");
    assertThat(weto.getTotalValue().add(weto.getFee())).isEqualByComparingTo("41.58");
    assertThat(weto.getSettledAmountSource()).isEqualTo(SettledAmountSource.USER_ENTERED);
  }

  @Test
  void fractionalSharesDeduceTheReceiptGrossFromNetAndBreakdown() {
    // WETO: 377.13248 × 0.11 = 41.4845728; el comprobante dice 41.48 + 0.10 = 41.58.
    Transaction weto = trade("BUY", "377.13248", "0.11", "0.10");
    weto.setBrokerCommission(new BigDecimal("0.10"));
    weto.setBrokerIva(BigDecimal.ZERO);
    weto.setOtherFees(BigDecimal.ZERO);

    weto.applySettlement(new BigDecimal("41.58"), null, SettledAmountSource.USER_ENTERED, null);

    assertThat(weto.settledCash()).isEqualByComparingTo("41.58");
    assertThat(weto.getReportedGrossAmount()).isEqualByComparingTo("41.48");
    assertThat(weto.getFee()).isEqualByComparingTo("0.10");
    assertThat(weto.getSettlementAdjustment()).isNull();
  }

  @Test
  void aFractionalSaleDeducesTheGrossByAddingTheCharges() {
    Transaction sell = trade("SELL", "2.5", "10.003", "0.25");
    sell.setBrokerCommission(new BigDecimal("0.25"));

    sell.applySettlement(new BigDecimal("24.75"), null, SettledAmountSource.USER_ENTERED, null);

    assertThat(sell.getReportedGrossAmount()).isEqualByComparingTo("25.00");
    assertThat(sell.getFee()).isEqualByComparingTo("0.25");
    assertThat(sell.getSettlementAdjustment()).isNull();
  }

  @Test
  void gbmReceiptWhoseBreakdownMatchesLeavesNoAdjustment() {
    Transaction fmty = trade("BUY", "100", "15.50", "4.49");
    fmty.setBrokerCommission(new BigDecimal("3.87"));
    fmty.setBrokerIva(new BigDecimal("0.62"));

    fmty.applySettlement(
        new BigDecimal("1554.49"), null, SettledAmountSource.BROKER_DOCUMENT, null);

    assertThat(fmty.settledCash()).isEqualByComparingTo("1554.49");
    assertThat(fmty.getFee()).isEqualByComparingTo("4.49");
    assertThat(fmty.getSettlementAdjustment()).isNull();
  }

  @Test
  void roundingTheBreakdownDoesNotExplainGoesToTheAdjustment() {
    Transaction fmty = trade("BUY", "100", "15.50", "4.49");
    fmty.setBrokerCommission(new BigDecimal("3.87"));
    fmty.setBrokerIva(new BigDecimal("0.62"));

    fmty.applySettlement(
        new BigDecimal("1554.50"), null, SettledAmountSource.BROKER_DOCUMENT, null);

    assertThat(fmty.getFee()).isEqualByComparingTo("4.50");
    // commission + iva + other_fees + settlement_adjustment = fee
    assertThat(fmty.getSettlementAdjustment()).isEqualByComparingTo("0.01");
  }

  @Test
  void driveWealthUsesTheReportedPrincipalAsGrossAndKeepsTheSettleDate() {
    Transaction crcl = trade("BUY", "0.95368698", "108.7988", "0.25");
    crcl.setBrokerCommission(new BigDecimal("0.25"));

    crcl.applySettlement(
        new BigDecimal("-104.01"),
        new BigDecimal("103.76"),
        SettledAmountSource.BROKER_DOCUMENT,
        LocalDate.of(2025, 6, 12));

    // Valor absoluto: el signo del comprobante no cuenta, el sentido lo da el tipo.
    assertThat(crcl.settledCash()).isEqualByComparingTo("104.01");
    assertThat(crcl.getReportedGrossAmount()).isEqualByComparingTo("103.76");
    assertThat(crcl.getFee()).isEqualByComparingTo("0.25");
    assertThat(crcl.getSettlementAdjustment()).isNull();
    assertThat(crcl.getSettlementDate()).isEqualTo(LocalDate.of(2025, 6, 12));
  }

  @Test
  void sellReceivesTheSettledAmountOrGrossMinusFee() {
    Transaction sell = trade("SELL", "1", "100", "1");
    assertThat(sell.settledCash()).isEqualByComparingTo("99");

    sell.applySettlement(new BigDecimal("98.75"), null, SettledAmountSource.USER_ENTERED, null);

    assertThat(sell.settledCash()).isEqualByComparingTo("98.75");
    assertThat(sell.getFee()).isEqualByComparingTo("1.25");
  }

  @Test
  void dividendIsNetOfWithholding() {
    Transaction dividend = trade("DIVIDEND", "0", "0", "0");
    dividend.setTotalValue(new BigDecimal("10.00"));

    assertThat(dividend.settledCash(new BigDecimal("1.50"))).isEqualByComparingTo("8.50");

    dividend.applySettlement(new BigDecimal("8.49"), null, SettledAmountSource.USER_ENTERED, null);

    assertThat(dividend.settledCash(new BigDecimal("1.50"))).isEqualByComparingTo("8.49");
    // En un dividendo el neto no reescribe la comisión.
    assertThat(dividend.getFee()).isEqualByComparingTo("0");
  }

  @Test
  void transferMovesNoCash() {
    assertThat(trade("TRANSFER", "5", "10", "0").settledCash()).isEqualByComparingTo("0");
  }

  @Test
  void legacyBuyWithoutTotalValueUsesQuantityTimesPrice() {
    Transaction legacy = trade("BUY", "2", "5", "1");
    legacy.setTotalValue(BigDecimal.ZERO);

    assertThat(legacy.settledCash()).isEqualByComparingTo("11");
  }

  @Test
  void clearingTheSettlementReturnsToTheDerivedPath() {
    Transaction weto = trade("BUY", "377.13248", "0.11", "0.10");
    weto.applySettlement(
        new BigDecimal("41.58"),
        null,
        SettledAmountSource.USER_ENTERED,
        LocalDate.of(2026, 11, 3));

    weto.clearSettlement();
    weto.setFee(new BigDecimal("0.10"));

    assertThat(weto.hasSettledAmount()).isFalse();
    assertThat(weto.getSettlementDate()).isNull();
    assertThat(weto.settledCash()).isEqualByComparingTo("41.5845728");
  }

  private static Transaction trade(String type, String quantity, String price, String fee) {
    BigDecimal qty = new BigDecimal(quantity);
    BigDecimal unit = new BigDecimal(price);
    return Transaction.builder()
        .transactionType(type)
        .quantity(qty)
        .pricePerUnit(unit)
        .totalValue(qty.multiply(unit))
        .fee(new BigDecimal(fee))
        .build();
  }
}
