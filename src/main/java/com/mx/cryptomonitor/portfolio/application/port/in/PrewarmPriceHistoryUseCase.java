package com.mx.cryptomonitor.portfolio.application.port.in;

import java.time.LocalDate;

/**
 * Precarga de cierres diarios al registrar una compra (ADR-0034 D11): la gráfica de esa posición
 * ya encuentra su historia en el almacén. Best-effort: si no se puede, la vista lo resuelve.
 */
public interface PrewarmPriceHistoryUseCase {

  /**
   * @param mic bolsa del listado; null si no se puede afirmar
   * @param currency moneda de la operación
   * @param from fecha de la operación
   */
  void prewarm(String symbol, String assetType, String mic, String currency, LocalDate from);
}
