package com.mx.cryptomonitor.marketdata.infrastructure.outbound.massive;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.configuration.MassiveProperties;

/**
 * Próximos festivos de la bolsa de EUA vía Massive ({@code /v1/marketstatus/upcoming}) como testigo
 * de la conciliación (ADR-0042 D1, F4). Trae NYSE/NASDAQ con {@code status} closed|early-close y
 * {@code close} en instante UTC, que se convierte a hora local de Nueva York.
 *
 * <p>Solo publica lo que viene: responde por el tramo de hoy a su último festivo, nunca por el
 * pasado. El {@code apiKey} viaja en la URL, así que ni la URL ni el mensaje de una excepción se
 * loguean (la ingesta registra solo la clase).
 */
@Component
public class MassiveUpcomingHolidayAdapter implements HolidayCalendarSource {

  private static final Duration TIMEOUT = Duration.ofSeconds(10);

  private final WebClient webClient;
  private final MassiveProperties massiveProperties;
  private final Clock clock;

  public MassiveUpcomingHolidayAdapter(
      WebClient webClient, MassiveProperties massiveProperties, Clock clock) {
    this.webClient = webClient;
    this.massiveProperties = massiveProperties;
    this.clock = clock;
  }

  @Override
  public HolidaySource source() {
    return HolidaySource.MASSIVE;
  }

  @Override
  public SourceKind kind() {
    return SourceKind.EXCHANGE_PROVIDER;
  }

  @Override
  public boolean supports(Market market) {
    return market == Market.US_EQUITY;
  }

  @Override
  public HolidaySnapshot observe(Market market, LocalDate from, LocalDate to) {
    if (market != Market.US_EQUITY
        || !StringUtils.hasText(massiveProperties.getBaseUrl())
        || !StringUtils.hasText(massiveProperties.getApiKey())) {
      return HolidaySnapshot.nothingCovered();
    }
    List<?> body =
        webClient
            .get()
            .uri(
                massiveProperties.getBaseUrl()
                    + "/v1/marketstatus/upcoming?apiKey="
                    + massiveProperties.getApiKey())
            .retrieve()
            .bodyToMono(List.class)
            .timeout(TIMEOUT)
            .block();
    List<HolidayObservation> upcoming = parse(body);
    LocalDate today = LocalDate.now(clock.withZone(Market.US_EQUITY.zone()));
    LocalDate last =
        upcoming.stream().map(HolidayObservation::date).max(Comparator.naturalOrder()).orElse(null);
    return HolidaySnapshot.withinPublishedWindow(from, to, today, last, upcoming);
  }

  private static List<HolidayObservation> parse(List<?> body) {
    if (body == null) {
      return List.of();
    }
    List<HolidayObservation> result = new ArrayList<>();
    Set<LocalDate> seen = new LinkedHashSet<>();
    for (Object item : body) {
      if (!(item instanceof Map<?, ?> row)) {
        continue;
      }
      // NYSE y NASDAQ son idénticos para equity de EUA: una sola fila por fecha.
      if (!"NYSE".equalsIgnoreCase(String.valueOf(row.get("exchange")))) {
        continue;
      }
      LocalDate date = parseDate(row.get("date"));
      if (date == null || isWeekend(date) || !seen.add(date)) {
        continue;
      }
      String status = String.valueOf(row.get("status"));
      LocalTime earlyClose =
          "early-close".equalsIgnoreCase(status) ? parseEtLocalTime(row.get("close")) : null;
      if (earlyClose == null && !"closed".equalsIgnoreCase(status)) {
        continue;
      }
      String name = row.get("name") == null ? "Holiday" : String.valueOf(row.get("name"));
      result.add(
          new HolidayObservation(
              Market.US_EQUITY,
              date,
              HolidaySource.MASSIVE,
              earlyClose == null ? HolidayVerdict.CLOSED : HolidayVerdict.EARLY_CLOSE,
              earlyClose,
              name));
    }
    return result;
  }

  private static LocalDate parseDate(Object value) {
    try {
      return value == null ? null : LocalDate.parse(String.valueOf(value));
    } catch (RuntimeException ex) {
      return null;
    }
  }

  private static LocalTime parseEtLocalTime(Object isoInstant) {
    if (isoInstant == null) {
      return null;
    }
    try {
      return Instant.parse(String.valueOf(isoInstant))
          .atZone(Market.US_EQUITY.zone())
          .toLocalTime();
    } catch (RuntimeException ex) {
      return null;
    }
  }

  private static boolean isWeekend(LocalDate date) {
    return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
  }
}
