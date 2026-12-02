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

  /**
   * Si el mercado no operó ese día (fin de semana o festivo de cierre total), según el calendario
   * conciliado (ADR-0042). Un mercado sin calendario nunca se da por cerrado: sin calendario no se
   * descarta nada. Pensado para filtrar al leer: si el calendario se corrige, la respuesta cambia.
   */
  boolean isClosedDay(String market, LocalDate date);

  /**
   * Sesión anterior a {@code date} (estrictamente antes), según el mismo calendario conciliado. Es
   * el "ayer" del resumen del día (ADR-0046 D2). Vacío si el mercado no tiene calendario.
   */
  default Optional<LocalDate> previousSession(String market, LocalDate date) {
    return Optional.empty();
  }

  /** Si la sesión regular está abierta en este momento. Un mercado sin calendario da false. */
  default boolean isOpenNow(String market) {
    return false;
  }
}
