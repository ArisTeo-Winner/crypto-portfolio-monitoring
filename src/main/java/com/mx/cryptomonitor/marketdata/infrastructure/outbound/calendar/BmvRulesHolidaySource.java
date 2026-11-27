package com.mx.cryptomonitor.marketdata.infrastructure.outbound.calendar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.BmvHolidayRules;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

/**
 * Las reglas de la BMV ({@link BmvHolidayRules}) como un testigo más (ADR-0042 D1), en lugar de un
 * respaldo oculto. No usan la red, así que siempre responden.
 *
 * <p>Solo desde 2006: antes, los feriados no se recorrían a lunes y las reglas darían fechas
 * falsas. Tampoco conocen la transmisión del Poder Ejecutivo del 1 de diciembre (2006, 2012, 2018)
 * ni los días extraordinarios; para eso están Banxico y las demás fuentes.
 */
@Component
public class BmvRulesHolidaySource implements HolidayCalendarSource {

  static final LocalDate FIRST_DAY = LocalDate.of(2006, 1, 1);

  @Override
  public HolidaySource source() {
    return HolidaySource.BMV_RULES;
  }

  @Override
  public SourceKind kind() {
    return SourceKind.RULES;
  }

  @Override
  public boolean supports(Market market) {
    return market == Market.MX_BMV;
  }

  @Override
  public HolidaySnapshot observe(Market market, LocalDate from, LocalDate to) {
    LocalDate start = from.isBefore(FIRST_DAY) ? FIRST_DAY : from;
    if (market != Market.MX_BMV || start.isAfter(to)) {
      return HolidaySnapshot.nothingCovered();
    }
    List<HolidayObservation> observations = new ArrayList<>();
    for (int year = start.getYear(); year <= to.getYear(); year++) {
      BmvHolidayRules.holidays(year)
          .forEach(
              (date, name) -> {
                if (!date.isBefore(start) && !date.isAfter(to)) {
                  observations.add(
                      HolidayObservation.closed(market, date, HolidaySource.BMV_RULES, name));
                }
              });
    }
    return new HolidaySnapshot(start, to, observations);
  }
}
