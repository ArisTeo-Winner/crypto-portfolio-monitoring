package com.mx.cryptomonitor.transaction.domain.friction;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException;

/**
 * Reglas del IVA capturado a mano que valen en cualquier mercado (ADR-0005, rev. 2026-11-29): el
 * IVA se cobra sobre la comisión, así que no puede existir sin ella ni pasar del 16 % de ella. La
 * tasa de la franja fronteriza (8 %) queda por debajo del tope.
 *
 * <p>No decide si una operación debe llevar IVA: eso depende de dónde se presta el servicio y lo
 * dice el comprobante. Un IVA en una operación fuera de México se acepta y se marca para revisión
 * ({@link ReviewReason#IVA_OUTSIDE_MX}).
 */
public final class ManualIvaPolicy {

  /**
   * Tope legal general del IVA sobre la comisión. Se usa solo si el tarifario no tiene la regla
   * publicada (ADR-0047 D6); se retira con las propiedades (D8.3).
   */
  public static final BigDecimal MAX_IVA_RATE = new BigDecimal("0.16");

  // Un centavo de holgura: GBM calcula el IVA sobre la comisión sin truncar.
  private static final BigDecimal TOLERANCE = new BigDecimal("0.01");

  private ManualIvaPolicy() {}

  /**
   * Con el tope legal general (16 %).
   *
   * @throws InvalidTransactionException si hay IVA sin comisión o mayor al 16 % de ella
   */
  public static void validate(BigDecimal commission, BigDecimal iva) {
    validate(commission, iva, MAX_IVA_RATE);
  }

  /**
   * Con la tasa general vigente en la fecha de la operación (ADR-0047 F2: la publicada en el
   * tarifario). Una tasa nula usa el tope legal.
   *
   * @throws InvalidTransactionException si hay IVA sin comisión o mayor a la tasa de ella
   */
  public static void validate(BigDecimal commission, BigDecimal iva, BigDecimal maxRate) {
    if (iva == null || iva.signum() <= 0) {
      return;
    }
    if (commission == null || commission.signum() <= 0) {
      throw new InvalidTransactionException(
          "El IVA se cobra sobre la comision: captura la comision del broker o deja el IVA en 0");
    }
    BigDecimal rate = maxRate == null ? MAX_IVA_RATE : maxRate;
    BigDecimal max = maxIvaFor(commission, rate);
    if (iva.compareTo(max) > 0) {
      throw new InvalidTransactionException(
          "El IVA no puede pasar del "
              + rate.movePointRight(2).stripTrailingZeros().toPlainString()
              + "% de la comision (maximo "
              + max.toPlainString()
              + " para una comision de "
              + commission.setScale(2, RoundingMode.HALF_UP).toPlainString()
              + ")");
    }
  }

  /** El IVA más alto que admite una comisión: 16 % a centavos, más un centavo de redondeo. */
  public static BigDecimal maxIvaFor(BigDecimal commission) {
    return maxIvaFor(commission, MAX_IVA_RATE);
  }

  /** El IVA más alto que admite una comisión con la tasa dada, más un centavo de redondeo. */
  public static BigDecimal maxIvaFor(BigDecimal commission, BigDecimal rate) {
    return commission.multiply(rate).setScale(2, RoundingMode.HALF_UP).add(TOLERANCE);
  }
}
