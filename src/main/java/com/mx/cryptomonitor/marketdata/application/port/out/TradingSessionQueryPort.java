package com.mx.cryptomonitor.marketdata.application.port.out;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Sesiones de un mercado (ADR-0034 D1 y R4): {@code US} usa el calendario de NYSE y {@code MX} el
 * de la BMV. Vacío si el mercado no tiene calendario.
 */
public interface TradingSessionQueryPort {

  /** Última sesión ya terminada: la de hoy cuenta solo después del cierre. */
  Optional<LocalDate> lastCompletedSession(String market);

  /** Hoy, en la zona del mercado, si hoy hay sesión; vacío en fin de semana o festivo. */
  Optional<LocalDate> tradingToday(String market);
}
