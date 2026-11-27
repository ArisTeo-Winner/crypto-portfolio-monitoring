package com.mx.cryptomonitor.marketdata.application.port.out;

import java.time.LocalDate;
import java.util.Set;

import com.mx.cryptomonitor.marketdata.domain.model.Market;

/**
 * El calendario conciliado de un mercado cambió (ADR-0042 D5): días que entraron, salieron o
 * cambiaron en {@code market_holiday}. Se publica dentro de la transacción que aplicó el cambio y
 * los oyentes lo atienden después del commit, para no recargar datos que aún no son visibles.
 */
public record MarketCalendarChangedEvent(Market market, Set<LocalDate> dates) {

  public MarketCalendarChangedEvent {
    dates = Set.copyOf(dates);
  }
}
