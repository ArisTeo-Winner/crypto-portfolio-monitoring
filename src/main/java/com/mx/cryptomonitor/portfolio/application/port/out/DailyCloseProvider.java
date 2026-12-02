package com.mx.cryptomonitor.portfolio.application.port.out;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Proveedor de cierres diarios para el almacén de ADR-0034. Se prueban en el orden de
 * {@code @Order}, solo los que atienden el mercado.
 */
public interface DailyCloseProvider {

  /** Nombre que se guarda con cada cierre ({@code provider}). */
  String name();

  /** {@code US} o {@code MX}. */
  boolean supports(String market);

  /** true si el precio ya trae los splits aplicados (DataBursatil); false si es el cierre crudo. */
  default boolean splitAdjusted(String market) {
    return false;
  }

  /**
   * Cierres de las sesiones de {@code [from, to]}. Lista vacía si no hubo sesiones o aún no se
   * publican; excepción si el proveedor falla o no conoce el símbolo, para probar el siguiente.
   */
  List<DailyClose> fetchDailyCloses(String market, String symbol, LocalDate from, LocalDate to);

  record DailyClose(LocalDate date, BigDecimal close) {}
}
