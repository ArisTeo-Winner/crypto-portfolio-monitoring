package com.mx.cryptomonitor.marketdata.infrastructure.outbound.banxico;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnFxRateHistoryProviderPort;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

import lombok.extern.slf4j.Slf4j;

/**
 * Árbitro de días pasados de la BMV (ADR-0042 D1, R2): Banxico no publica el FIX (serie SF43718) en
 * día inhábil bancario, y la BMV opera exactamente en días hábiles bancarios. Un día entre semana
 * con FIX tuvo sesión; uno sin FIX fue festivo. No dice nada del futuro.
 *
 * <p>Se consulta por año: si un año falla, la cobertura se queda en el anterior y lo ya observado
 * de los años siguientes se conserva. Un año completo sin ningún FIX se toma como falla de la
 * respuesta, no como un año sin sesiones.
 */
@Component
@Slf4j
public class BanxicoFixEvidenceSource implements HolidayCalendarSource {

  private final UsdMxnFxRateHistoryProviderPort banxico;
  private final String token;
  private final Clock clock;

  public BanxicoFixEvidenceSource(
      UsdMxnFxRateHistoryProviderPort banxico,
      @Value("${banxico.token:}") String token,
      Clock clock) {
    this.banxico = banxico;
    this.token = token;
    this.clock = clock;
  }

  @Override
  public HolidaySource source() {
    return HolidaySource.BANXICO_FIX;
  }

  @Override
  public SourceKind kind() {
    return SourceKind.EVIDENCE;
  }

  @Override
  public boolean supports(Market market) {
    return market == Market.MX_BMV;
  }

  @Override
  public HolidaySnapshot observe(Market market, LocalDate from, LocalDate to) {
    // El FIX del día se publica a mediodía; solo se juzgan días ya terminados.
    LocalDate yesterday = LocalDate.now(clock.withZone(Market.MX_BMV.zone())).minusDays(1);
    LocalDate end = to.isAfter(yesterday) ? yesterday : to;
    if (market != Market.MX_BMV || !StringUtils.hasText(token) || from.isAfter(end)) {
      return HolidaySnapshot.nothingCovered();
    }
    List<HolidayObservation> observations = new ArrayList<>();
    LocalDate coveredTo = null;
    for (LocalDate chunkStart = from;
        !chunkStart.isAfter(end);
        chunkStart = chunkStart.withDayOfYear(1).plusYears(1)) {
      LocalDate chunkEnd = min(chunkStart.withMonth(12).withDayOfMonth(31), end);
      Map<LocalDate, BigDecimal> fix;
      try {
        fix = banxico.fetchUsdMxnRates(chunkStart, chunkEnd);
      } catch (RuntimeException ex) {
        if (coveredTo == null) {
          throw ex;
        }
        log.warn(
            "Banxico no respondió para {}..{}; la evidencia queda hasta {}",
            chunkStart,
            chunkEnd,
            coveredTo);
        break;
      }
      if (fix.isEmpty() && weekdaysBetween(chunkStart, chunkEnd) > 5) {
        log.warn("Banxico devolvió el tramo {}..{} sin FIX; se ignora", chunkStart, chunkEnd);
        break;
      }
      for (LocalDate day = chunkStart; !day.isAfter(chunkEnd); day = day.plusDays(1)) {
        if (isWeekend(day)) {
          continue;
        }
        observations.add(
            fix.containsKey(day)
                ? HolidayObservation.open(market, day, HolidaySource.BANXICO_FIX)
                : HolidayObservation.closed(
                    market, day, HolidaySource.BANXICO_FIX, "Dia inhabil bancario"));
      }
      coveredTo = chunkEnd;
    }
    return coveredTo == null
        ? HolidaySnapshot.nothingCovered()
        : new HolidaySnapshot(from, coveredTo, observations);
  }

  private static long weekdaysBetween(LocalDate from, LocalDate to) {
    return from.datesUntil(to.plusDays(1)).filter(d -> !isWeekend(d)).count();
  }

  private static boolean isWeekend(LocalDate date) {
    return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
  }

  private static LocalDate min(LocalDate a, LocalDate b) {
    return a.isBefore(b) ? a : b;
  }
}
