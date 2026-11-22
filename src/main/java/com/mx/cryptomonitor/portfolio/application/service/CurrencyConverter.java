package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;

/**
 * Conversión entre la moneda de una posición y la moneda en que se presenta (ADR-0032 D5).
 *
 * <p>El tipo de cambio depende de lo que representa la cifra:
 *
 * <ul>
 *   <li>lo pagado (costo, precio de una operación) se convierte con el del <b>día de la
 *       operación</b>: {@link #atTradeDate};
 *   <li>lo que vale hoy (valor actual, precio de mercado) con el de <b>hoy</b>: {@link #atToday}.
 * </ul>
 *
 * <p>Solo hay tipo de cambio USD/MXN. Cualquier otro par devuelve vacío y el llamador decide: nunca
 * se suma una cifra en otra moneda como si fuera de la misma.
 */
@Component
public class CurrencyConverter {

  public static final String USD = "USD";
  public static final String MXN = "MXN";
  private static final int SCALE = 8;

  private final FxRatePort fxRatePort;
  private final FxRateHistoryPort fxRateHistoryPort;

  /**
   * @param fxRatePort tipo de cambio de hoy; null = el del histórico con fecha de hoy
   */
  @Autowired
  public CurrencyConverter(FxRatePort fxRatePort, FxRateHistoryPort fxRateHistoryPort) {
    this.fxRatePort = fxRatePort;
    this.fxRateHistoryPort = fxRateHistoryPort;
  }

  /** Moneda de una operación o posición: sin moneda es USD, como en el resto del motor. */
  public static String normalize(String currency) {
    return currency == null || currency.isBlank() ? USD : currency.trim().toUpperCase(Locale.ROOT);
  }

  public static boolean same(String left, String right) {
    return normalize(left).equals(normalize(right));
  }

  public Optional<BigDecimal> atTradeDate(
      BigDecimal amount, String from, String to, LocalDate tradeDate) {
    return convert(
        amount,
        from,
        to,
        () ->
            tradeDate == null || fxRateHistoryPort == null
                ? Optional.empty()
                : fxRateHistoryPort.usdMxnRateOn(tradeDate));
  }

  public Optional<BigDecimal> atToday(BigDecimal amount, String from, String to) {
    return convert(amount, from, to, this::todayRate);
  }

  /** Pesos por dólar de hoy, si lo hay. */
  public Optional<BigDecimal> todayUsdMxnRate() {
    return todayRate();
  }

  private Optional<BigDecimal> todayRate() {
    if (fxRatePort != null) {
      return fxRatePort.usdMxnRate().filter(r -> r.signum() > 0);
    }
    return fxRateHistoryPort == null
        ? Optional.empty()
        : fxRateHistoryPort.usdMxnRateOn(LocalDate.now()).filter(r -> r.signum() > 0);
  }

  private static Optional<BigDecimal> convert(
      BigDecimal amount, String from, String to, Supplier<Optional<BigDecimal>> usdMxnRate) {
    if (amount == null) {
      return Optional.empty();
    }
    String source = normalize(from);
    String target = normalize(to);
    if (source.equals(target)) {
      return Optional.of(amount);
    }
    if (!isUsdMxnPair(source, target)) {
      return Optional.empty();
    }
    Optional<BigDecimal> rate = usdMxnRate.get().filter(r -> r.signum() > 0);
    if (rate.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        USD.equals(source)
            ? amount.multiply(rate.get())
            : amount.divide(rate.get(), SCALE, RoundingMode.HALF_UP));
  }

  private static boolean isUsdMxnPair(String source, String target) {
    return (USD.equals(source) && MXN.equals(target)) || (MXN.equals(source) && USD.equals(target));
  }
}
