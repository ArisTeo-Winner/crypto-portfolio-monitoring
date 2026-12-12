package com.mx.cryptomonitor.portfolio.application.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Resumen del día (ADR-0046): cuánto cambió el portafolio desde el último cierre de cada mercado y
 * por qué. Importes en la moneda base ({@code presentation.displayCurrency}), redondeados a
 * centavos; los totales son la suma de los renglones (D6.2). Precios en la moneda del listado.
 *
 * @param status {@code LIVE} si algún renglón usa precio en vivo; {@code CLOSED} si todo es cierre
 * @param complete false si algún renglón quedó fuera del total por falta de datos
 */
public record DailySummaryResponse(
    Instant asOf,
    String status,
    boolean complete,
    List<String> missingPreviousClose,
    MoneyPresentation presentation,
    Totals totals,
    List<Group> groups,
    PortfolioScopeView scope) {

  /** Compat: sin eco de scope (tests previos a ADR-0052). */
  public DailySummaryResponse(
      Instant asOf,
      String status,
      boolean complete,
      List<String> missingPreviousClose,
      MoneyPresentation presentation,
      Totals totals,
      List<Group> groups) {
    this(asOf, status, complete, missingPreviousClose, presentation, totals, groups, null);
  }

  /**
   * La cascada del D4: {@code previousValue + purchases − sales + priceMove + tradingResult −
   * commissions + accruedInterest + fxEffect + other = currentValue}. {@code dayGain} suma además
   * los dividendos cobrados, que no quedan en el valor.
   */
  public record Totals(
      BigDecimal previousValue,
      BigDecimal currentValue,
      BigDecimal purchases,
      BigDecimal sales,
      BigDecimal priceMove,
      BigDecimal tradingResult,
      BigDecimal commissions,
      BigDecimal accruedInterest,
      BigDecimal fxEffect,
      BigDecimal other,
      BigDecimal dividendsReceived,
      BigDecimal dayGain,
      BigDecimal dayReturnPercent) {}

  public record Group(String assetType, Totals subtotal, List<Row> rows) {}

  /**
   * @param reference contra qué se compara el renglón
   * @param flags {@code NO_PREVIOUS_CLOSE}, {@code NO_CURRENT_PRICE}, {@code NO_FX_RATE}, {@code
   *     SPLIT_TODAY}, {@code BOUGHT_TODAY}, {@code UNEXPLAINED}, {@code DELISTED}; un renglón con
   *     alguno de los tres primeros no entra al total y sus importes del día van en null. {@code
   *     DELISTED} sí entra: su valor se queda en el último válido y su cambio es cero
   */
  public record Row(
      String symbol,
      String listingCurrency,
      Reference reference,
      BigDecimal quantityPrevious,
      BigDecimal quantityCurrent,
      BigDecimal pricePrevious,
      BigDecimal priceCurrent,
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
      BigDecimal dividendsReceived,
      BigDecimal dayChange,
      BigDecimal dayChangePercent,
      List<String> flags) {}

  /**
   * @param kind {@code PREVIOUS_SESSION} (cierre de la sesión anterior de su bolsa), {@code
   *     UTC_MIDNIGHT} (cripto, 00:00 UTC) o {@code ACCRUAL} (bono, devengo del día anterior)
   * @param previousDate fecha del "ayer"
   * @param currentDate fecha del "hoy": la sesión en curso o la última terminada
   * @param live si el precio de hoy es en vivo
   */
  public record Reference(
      String kind, LocalDate previousDate, LocalDate currentDate, boolean live) {}
}
