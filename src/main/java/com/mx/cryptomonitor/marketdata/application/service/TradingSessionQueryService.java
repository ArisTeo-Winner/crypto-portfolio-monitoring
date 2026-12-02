package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketStatusSnapshot;

import lombok.RequiredArgsConstructor;

/** Misma regla de "última sesión terminada" que la retención del cierre (ADR-0033). */
@Service
@RequiredArgsConstructor
public class TradingSessionQueryService implements TradingSessionQueryPort {

  // Un mercado no cierra más de dos semanas seguidas: tope por si falta el calendario.
  private static final int MAX_DAYS_BACK = 15;

  private final TradingCalendarService calendar;
  private final Clock clock;

  @Override
  public Optional<LocalDate> lastCompletedSession(String market) {
    return marketOf(market).map(m -> lastCompleted(m, clock.instant()));
  }

  @Override
  public Optional<LocalDate> tradingToday(String market) {
    return marketOf(market)
        .flatMap(
            m -> {
              LocalDate today = clock.instant().atZone(m.zone()).toLocalDate();
              return calendar.isTradingDay(m, today) ? Optional.of(today) : Optional.empty();
            });
  }

  /**
   * ADR-0042 D6: lee solo el calendario conciliado ({@code market_holiday}), que ya trae el
   * histórico de la BMV desde 2006. Las reglas dejaron de ser un respaldo oculto: son un testigo
   * más de la conciliación, y lo que decida la evidencia (incluido un ajuste manual) es lo que vale
   * aquí.
   */
  @Override
  public boolean isClosedDay(String market, LocalDate date) {
    return marketOf(market).map(m -> !calendar.isTradingDay(m, date)).orElse(false);
  }

  @Override
  public Optional<LocalDate> previousSession(String market, LocalDate date) {
    return marketOf(market)
        .map(
            m -> {
              LocalDate candidate = date.minusDays(1);
              for (int i = 0; i < MAX_DAYS_BACK && !calendar.isTradingDay(m, candidate); i++) {
                candidate = candidate.minusDays(1);
              }
              return candidate;
            });
  }

  @Override
  public boolean isOpenNow(String market) {
    return marketOf(market).map(m -> calendar.isOpenNow(m, clock.instant())).orElse(false);
  }

  private LocalDate lastCompleted(Market market, Instant now) {
    MarketStatusSnapshot status = calendar.statusAt(market, now);
    LocalDate today = now.atZone(market.zone()).toLocalDate();
    // Abierto, o antes de la apertura de hoy: la sesión de hoy todavía no termina.
    boolean todayPending =
        status.isOpen()
            || (status.nextChangeAt() != null
                && status.nextChangeAt().atZone(market.zone()).toLocalDate().equals(today));
    LocalDate candidate = todayPending ? today.minusDays(1) : today;
    for (int i = 0; i < MAX_DAYS_BACK && !calendar.isTradingDay(market, candidate); i++) {
      candidate = candidate.minusDays(1);
    }
    return candidate;
  }

  private static Optional<Market> marketOf(String market) {
    if ("US".equalsIgnoreCase(market)) {
      return Optional.of(Market.US_EQUITY);
    }
    if ("MX".equalsIgnoreCase(market)) {
      return Optional.of(Market.MX_BMV);
    }
    return Optional.empty();
  }
}
