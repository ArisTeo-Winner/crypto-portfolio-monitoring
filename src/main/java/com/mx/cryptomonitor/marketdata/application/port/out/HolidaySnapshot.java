package com.mx.cryptomonitor.marketdata.application.port.out;

import java.time.LocalDate;
import java.util.List;

import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;

/**
 * Lo que una fuente dijo y qué rango revisó de verdad (ADR-0042 D1). La cobertura importa: API
 * Ninjas en plan gratis solo revisa el año en curso y Banxico solo días ya pasados, así que pedir
 * 2006–2027 no significa que hayan dicho algo de todo ese rango.
 *
 * @param coveredFrom primer día revisado; null si la fuente no revisó nada del rango pedido
 */
public record HolidaySnapshot(
    LocalDate coveredFrom, LocalDate coveredTo, List<HolidayObservation> observations) {

  public HolidaySnapshot {
    observations = List.copyOf(observations);
  }

  public static HolidaySnapshot nothingCovered() {
    return new HolidaySnapshot(null, null, List.of());
  }

  /**
   * Para una fuente que solo publica una ventana propia (Finnhub: unos años; Massive: los próximos
   * meses): solo responde por el tramo donde tiene datos, {@code [dataFrom, dataTo]} recortado a lo
   * pedido. Fuera de esa ventana no dijo nada, así que no borra lo que había dicho antes.
   */
  public static HolidaySnapshot withinPublishedWindow(
      LocalDate from,
      LocalDate to,
      LocalDate dataFrom,
      LocalDate dataTo,
      List<HolidayObservation> observations) {
    if (dataFrom == null || dataTo == null) {
      return nothingCovered();
    }
    LocalDate start = dataFrom.isAfter(from) ? dataFrom : from;
    LocalDate end = dataTo.isBefore(to) ? dataTo : to;
    if (start.isAfter(end)) {
      return nothingCovered();
    }
    return new HolidaySnapshot(
        start,
        end,
        observations.stream()
            .filter(o -> !o.date().isBefore(start) && !o.date().isAfter(end))
            .toList());
  }

  public boolean coversAnything() {
    return coveredFrom != null && coveredTo != null && !coveredFrom.isAfter(coveredTo);
  }
}
