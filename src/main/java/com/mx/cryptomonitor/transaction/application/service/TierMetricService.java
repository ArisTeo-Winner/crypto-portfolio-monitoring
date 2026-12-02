package com.mx.cryptomonitor.transaction.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

import lombok.RequiredArgsConstructor;

/**
 * Escalón de comisión del usuario (ADR-0047 D2). Lo calcula {@code transaction} con sus propias
 * operaciones; a {@code ratebook} solo le llega el número. La tarifa publicada dice qué base usar
 * ({@code tierBasis}) y en qué unidad ({@code tierUnit}).
 *
 * <p>La ventana termina el día anterior a la operación: el escalón se decide con lo ya operado. El
 * resultado solo es exacto si el usuario registró todas sus operaciones de ese broker; por eso la
 * tasa impresa en el comprobante manda sobre él.
 */
@Service
@RequiredArgsConstructor
public class TierMetricService {

  private static final ZoneId BUSINESS_ZONE = ZoneId.of("America/Mexico_City");
  private static final String BMV = "MX";
  private static final int BUSINESS_DAYS_WINDOW = 30;
  // Tope de búsqueda hacia atrás: 30 días hábiles caben de sobra en 60 naturales.
  private static final int MAX_CALENDAR_LOOKBACK = 60;

  private final TransactionRepository transactions;
  private final RateQueryPort rates;
  private final TradingSessionQueryPort sessions;

  /**
   * @param brokerCode código del broker en el tarifario ({@code GBM}, {@code ACTINVER_TRADE}…)
   * @param tierBasis base del escalón de la tarifa publicada
   * @param tierUnit unidad: moneda del monto operado o {@code SHARES}
   * @param tradeDate fecha de la operación que se va a cotizar
   * @return vacío si la tarifa no tiene escalones o la base no se conoce
   */
  @Transactional(readOnly = true)
  public Optional<BigDecimal> metric(
      UUID userId, String brokerCode, String tierBasis, String tierUnit, LocalDate tradeDate) {
    if (userId == null || brokerCode == null || tierBasis == null || tradeDate == null) {
      return Optional.empty();
    }
    return switch (tierBasis) {
      case "AVG_TRADED_3M" ->
          Optional.of(
              traded(userId, brokerCode, tierUnit, tradeDate.minusMonths(3), tradeDate)
                  .divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP));
      case "SUM_TRADED_30_BUSINESS_DAYS" ->
          Optional.of(traded(userId, brokerCode, tierUnit, businessDaysBack(tradeDate), tradeDate));
      case "VOLUME_30D" ->
          Optional.of(traded(userId, brokerCode, tierUnit, tradeDate.minusDays(30), tradeDate));
      case "SHARES_MONTH" ->
          Optional.of(shares(userId, brokerCode, tradeDate.withDayOfMonth(1), tradeDate));
      default -> Optional.empty();
    };
  }

  /** Monto operado (compras + ventas) en la moneda de la tarifa, en [from, to). */
  private BigDecimal traded(
      UUID userId, String brokerCode, String currency, LocalDate from, LocalDate to) {
    BigDecimal total = BigDecimal.ZERO;
    for (Object[] row : rowsOf(userId, brokerCode, from, to)) {
      String rowCurrency = row[1] == null ? null : row[1].toString().trim().toUpperCase(Locale.ROOT);
      // Solo cuenta lo operado en la unidad del escalón: un monto en dólares no suma pesos.
      if (currency != null && !currency.equals(rowCurrency)) {
        continue;
      }
      if (row[2] instanceof BigDecimal amount) {
        total = total.add(amount.abs());
      }
    }
    return total;
  }

  private BigDecimal shares(UUID userId, String brokerCode, LocalDate from, LocalDate to) {
    BigDecimal total = BigDecimal.ZERO;
    for (Object[] row : rowsOf(userId, brokerCode, from, to)) {
      if (row[3] instanceof BigDecimal quantity) {
        total = total.add(quantity.abs());
      }
    }
    return total;
  }

  private List<Object[]> rowsOf(UUID userId, String brokerCode, LocalDate from, LocalDate to) {
    Map<String, Boolean> sameBroker = new HashMap<>();
    return transactions
        .findTierTrades(
            userId,
            from.atStartOfDay(BUSINESS_ZONE).toOffsetDateTime(),
            to.atStartOfDay(BUSINESS_ZONE).toOffsetDateTime())
        .stream()
        .filter(
            row ->
                row[0] != null
                    && sameBroker.computeIfAbsent(
                        row[0].toString(),
                        name -> rates.resolveBroker(name).map(brokerCode::equals).orElse(false)))
        .toList();
  }

  /**
   * Inicio de la ventana de 30 días hábiles bancarios previos (Bursanet), con el calendario de la
   * BMV (ADR-0042). Sin calendario, solo se descartan los fines de semana.
   */
  private LocalDate businessDaysBack(LocalDate tradeDate) {
    LocalDate day = tradeDate;
    int counted = 0;
    for (int i = 0; i < MAX_CALENDAR_LOOKBACK && counted < BUSINESS_DAYS_WINDOW; i++) {
      day = day.minusDays(1);
      boolean weekend = day.getDayOfWeek().getValue() >= 6;
      if (!weekend && !sessions.isClosedDay(BMV, day)) {
        counted++;
      }
    }
    return day;
  }
}
