package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;

import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;

/**
 * Tipos de cambio de una petición para llevar series y montos a la moneda base (ADR-0044 D2): una
 * sola lectura del rango, compartida por todo lo que se convierta en esa petición. Los días
 * anteriores a hoy usan su FIX (en fin de semana o festivo, el anterior); hoy usa el tipo de cambio
 * de hoy, el mismo de las tarjetas, para que el último punto cuadre con ellas. Lo que ya está en la
 * base no se toca.
 *
 * <p>Lo usan la gráfica total (ADR-0044 F1) y la de un activo (F3). Solo conoce el par USD/MXN.
 */
public final class BaseCurrencyFx {

  private static final int SCALE = 8;

  private final String base;
  private final LocalDate from;
  private final FxRateHistoryPort fxRateHistoryPort;
  private final CurrencyConverter currencyConverter;
  private NavigableMap<LocalDate, BigDecimal> fix;
  private BigDecimal today;

  /**
   * @param from primer día que se va a convertir: la lectura del FIX empieza ahí
   * @param currencyConverter tipo de cambio de hoy; null = el último FIX
   */
  public BaseCurrencyFx(
      String base,
      Instant from,
      FxRateHistoryPort fxRateHistoryPort,
      CurrencyConverter currencyConverter) {
    this.base = base;
    this.from = from.atZone(ZoneOffset.UTC).toLocalDate();
    this.fxRateHistoryPort = fxRateHistoryPort;
    this.currencyConverter = currencyConverter;
  }

  public String base() {
    return base;
  }

  /** Si hay regla para llevar esa moneda a la base (la misma o el par USD/MXN). */
  public boolean canConvert(String sourceCurrency) {
    String source = CurrencyConverter.normalize(sourceCurrency);
    return base.equals(source) || isUsdMxnPair(source, base);
  }

  /** Cada punto con el tipo de cambio de su día; sin tipo de cambio el punto se omite. */
  public List<PricePoint> convert(List<PricePoint> series, String sourceCurrency) {
    String source = CurrencyConverter.normalize(sourceCurrency);
    if (series.isEmpty() || !isUsdMxnPair(source, base)) {
      return series;
    }
    load();
    LocalDate todayDate = LocalDate.now(ZoneOffset.UTC);
    List<PricePoint> converted = new ArrayList<>(series.size());
    for (PricePoint point : series) {
      BigDecimal rate = rateFor(point.time().atZone(ZoneOffset.UTC).toLocalDate(), todayDate);
      // Sin tipo de cambio el punto se omite: no se suma en otra moneda.
      if (rate != null && rate.signum() > 0) {
        converted.add(
            new PricePoint(point.time(), convertUsdMxn(point.price(), source, base, rate)));
      }
    }
    return converted;
  }

  /**
   * Un monto de un día (el precio de una operación) con el tipo de cambio de ese día. Sin tipo de
   * cambio se devuelve vacío: el que llama decide si lo omite.
   */
  public Optional<BigDecimal> convertOn(BigDecimal amount, String sourceCurrency, LocalDate day) {
    String source = CurrencyConverter.normalize(sourceCurrency);
    if (amount == null || !isUsdMxnPair(source, base)) {
      return Optional.ofNullable(amount);
    }
    load();
    BigDecimal rate = rateFor(day, LocalDate.now(ZoneOffset.UTC));
    if (rate == null || rate.signum() <= 0) {
      return Optional.empty();
    }
    return Optional.of(convertUsdMxn(amount, source, base, rate));
  }

  private BigDecimal rateFor(LocalDate day, LocalDate todayDate) {
    if (!day.isBefore(todayDate) && today != null) {
      return today;
    }
    Map.Entry<LocalDate, BigDecimal> entry = fix.floorEntry(day);
    if (entry == null) {
      entry = fix.firstEntry();
    }
    return entry != null ? entry.getValue() : today;
  }

  private void load() {
    if (fix != null) {
      return;
    }
    LocalDate todayDate = LocalDate.now(ZoneOffset.UTC);
    fix =
        fxRateHistoryPort.usdMxnRatesBetween(from.isAfter(todayDate) ? todayDate : from, todayDate);
    today =
        currencyConverter != null
            ? currencyConverter.todayUsdMxnRate().orElse(null)
            : Optional.ofNullable(fix.lastEntry()).map(Map.Entry::getValue).orElse(null);
  }

  static boolean isUsdMxnPair(String from, String to) {
    return (CurrencyConverter.USD.equals(from) && CurrencyConverter.MXN.equals(to))
        || (CurrencyConverter.MXN.equals(from) && CurrencyConverter.USD.equals(to));
  }

  static BigDecimal convertUsdMxn(
      BigDecimal amount, String from, String to, BigDecimal usdMxnRate) {
    if (CurrencyConverter.USD.equals(from) && CurrencyConverter.MXN.equals(to)) {
      return amount.multiply(usdMxnRate).setScale(SCALE, RoundingMode.HALF_UP);
    }
    if (CurrencyConverter.MXN.equals(from) && CurrencyConverter.USD.equals(to)) {
      return amount.divide(usdMxnRate, SCALE, RoundingMode.HALF_UP);
    }
    return amount;
  }
}
