package com.mx.cryptomonitor.marketdata.application.port.out;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Cierres diarios de un listado en su propia bolsa, en la moneda en que cotiza ahí (ADR-0034 rev.
 * 2). Hoy solo la BMV ({@code XMEX}, pesos). DataBursatil entrega el precio ajustado por splits,
 * no por dividendos.
 */
public interface ListingPriceHistoryPort {

  /**
   * @return vacío si la bolsa no tiene histórico propio o el proveedor no conoce el listado; una
   *     lista vacía si lo conoce pero no hubo sesiones en el rango
   */
  Optional<List<ListingClose>> dailyCloses(
      String symbol, String mic, LocalDate from, LocalDate to);

  record ListingClose(LocalDate date, BigDecimal close) {}
}
