package com.mx.cryptomonitor.transaction.domain.dividend;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Calcula la cadena fiscal de un dividendo en efectivo (ADR-0014 F3c). Para una seguridad
 * extranjera (US) en una cuenta mexicana la retencion es en cadena: primero el pais de origen
 * (W-8BEN, 10%), luego Mexico retiene su 10% sobre el ingreso <b>ya neto</b> de la retencion de
 * origen.
 *
 * <pre>
 *   gross         = cantidad x DPS
 *   sourceWithheld = gross x sourceRate
 *   afterSource    = gross - sourceWithheld
 *   localWithheld  = afterSource x localRate
 *   net            = gross - sourceWithheld - localWithheld
 * </pre>
 *
 * <p>Ejemplo GOOGL $0.20/accion, 1 accion: source=0.02, afterSource=0.18, local=0.018, net=0.162.
 *
 * <p>Las tasas vienen de {@link DividendTaxRates} (externalizadas desde {@code dividend.tax.*}); el
 * constructor sin argumentos usa las estandar. El neto se calcula como residuo exacto para
 * preservar la invariante {@code source + local + net == gross}.
 */
public final class DividendTaxCalculator {

  private static final int MONEY_SCALE = 8;

  private final DividendTaxRates rates;

  public DividendTaxCalculator() {
    this(DividendTaxRates.standard());
  }

  public DividendTaxCalculator(DividendTaxRates rates) {
    this.rates = rates != null ? rates : DividendTaxRates.standard();
  }

  /** Dividendo de una seguridad extranjera (US) en cuenta mexicana: retencion US seguida de MX. */
  public DividendTaxBreakdown foreignCashDividend(
      BigDecimal quantity, BigDecimal dividendPerShare) {
    return cashDividend(quantity, dividendPerShare, "US");
  }

  /**
   * Dividendo en efectivo con la retencion de origen del pais del emisor (ADR-0040 F5): EUA retiene
   * su tasa (W-8BEN) antes que Mexico; una emisora mexicana no tiene retencion de origen. Un pais
   * sin tasa en la tabla usa la tasa de origen de EUA, como antes de F5.
   */
  public DividendTaxBreakdown cashDividend(
      BigDecimal quantity, BigDecimal dividendPerShare, String originCountry) {
    BigDecimal sourceRate =
        rates.sourceRateFor(originCountry).orElse(rates.sourceWithholdingRate());
    BigDecimal gross = money(amount(quantity).multiply(amount(dividendPerShare)));
    BigDecimal sourceWithheld = money(gross.multiply(amount(sourceRate)));
    BigDecimal afterSource = gross.subtract(sourceWithheld);
    BigDecimal localWithheld = money(afterSource.multiply(rates.localWithholdingRate()));
    BigDecimal totalWithheld = sourceWithheld.add(localWithheld);
    BigDecimal net = gross.subtract(totalWithheld);
    return new DividendTaxBreakdown(gross, sourceWithheld, localWithheld, totalWithheld, net);
  }

  /**
   * Cadena fiscal con tasas explícitas (ADR-0047 F2: las de la regla publicada en la fecha de
   * pago).
   *
   * @param localOnGross si la retención local va sobre el bruto ({@code ON_GROSS_DIVIDEND}); si no,
   *     sobre lo que queda después de la de origen ({@code ON_NET_AFTER_FOREIGN})
   */
  public DividendTaxBreakdown cashDividend(
      BigDecimal quantity,
      BigDecimal dividendPerShare,
      BigDecimal sourceRate,
      BigDecimal localRate,
      boolean localOnGross) {
    BigDecimal gross = money(amount(quantity).multiply(amount(dividendPerShare)));
    BigDecimal sourceWithheld = money(gross.multiply(amount(sourceRate)));
    BigDecimal localBase = localOnGross ? gross : gross.subtract(sourceWithheld);
    BigDecimal localWithheld = money(localBase.multiply(amount(localRate)));
    BigDecimal totalWithheld = sourceWithheld.add(localWithheld);
    BigDecimal net = gross.subtract(totalWithheld);
    return new DividendTaxBreakdown(gross, sourceWithheld, localWithheld, totalWithheld, net);
  }

  /**
   * Tasas configuradas ({@code dividend.tax.*}): el respaldo si el tarifario no responde (D8.2).
   */
  public DividendTaxRates rates() {
    return rates;
  }

  private BigDecimal money(BigDecimal value) {
    return amount(value).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
  }

  private BigDecimal amount(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }
}
