package com.mx.cryptomonitor.marketdata.infrastructure.outbound.finnhub;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

/**
 * Calendario de la bolsa de EUA vía Finnhub ({@code /stock/market-holiday?exchange=US}) como
 * testigo de la conciliación (ADR-0042 D1, F4). {@code tradingHour} vacío = cierre total;
 * "09:30-13:00" = medio día con cierre a la hora tras el guion. Token en header ({@code
 * X-Finnhub-Token}), nunca en la URL.
 *
 * <p>Finnhub publica una ventana de pocos años: solo responde por el tramo donde trae datos. Una
 * respuesta 4xx/5xx lanza excepción para que la ingesta conserve lo que dijo antes.
 */
@Component
public class FinnhubHolidayAdapter implements HolidayCalendarSource {

  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

  private final WebClient webClient;
  private final String baseUrl;
  private final String token;

  public FinnhubHolidayAdapter(
      WebClient webClient,
      @Value("${finnhub.base-url:https://finnhub.io/api/v1}") String baseUrl,
      @Value("${finnhub.api-key:}") String token) {
    this.webClient = webClient;
    this.baseUrl = baseUrl;
    this.token = token;
  }

  @Override
  public HolidaySource source() {
    return HolidaySource.FINNHUB;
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
        || !StringUtils.hasText(baseUrl)
        || !StringUtils.hasText(token)) {
      return HolidaySnapshot.nothingCovered();
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> body =
        webClient
            .get()
            .uri(baseUrl + "/stock/market-holiday?exchange=US")
            .header("X-Finnhub-Token", token)
            .retrieve()
            .bodyToMono(Map.class)
            .timeout(TIMEOUT)
            .block();
    List<HolidayObservation> all = parse(body);
    return HolidaySnapshot.withinPublishedWindow(
        from,
        to,
        all.stream().map(HolidayObservation::date).min(Comparator.naturalOrder()).orElse(null),
        all.stream().map(HolidayObservation::date).max(Comparator.naturalOrder()).orElse(null),
        all.stream().filter(o -> !isWeekend(o.date())).toList());
  }

  private static List<HolidayObservation> parse(Map<String, Object> body) {
    if (body == null || !(body.get("data") instanceof List<?> data)) {
      return List.of();
    }
    List<HolidayObservation> result = new ArrayList<>();
    for (Object item : data) {
      if (!(item instanceof Map<?, ?> row) || row.get("atDate") == null) {
        continue;
      }
      LocalDate date;
      try {
        date = LocalDate.parse(String.valueOf(row.get("atDate")));
      } catch (RuntimeException ex) {
        continue;
      }
      String name = row.get("eventName") == null ? "Holiday" : String.valueOf(row.get("eventName"));
      LocalTime earlyClose = parseEarlyClose(row.get("tradingHour"));
      result.add(
          new HolidayObservation(
              Market.US_EQUITY,
              date,
              HolidaySource.FINNHUB,
              earlyClose == null ? HolidayVerdict.CLOSED : HolidayVerdict.EARLY_CLOSE,
              earlyClose,
              name));
    }
    return result;
  }

  // tradingHour: "" = cierre total (null); "09:30-13:00" = medio día => 13:00.
  private static LocalTime parseEarlyClose(Object tradingHour) {
    String value = tradingHour == null ? "" : String.valueOf(tradingHour).trim();
    int dash = value.indexOf('-');
    if (dash < 0 || dash + 1 >= value.length()) {
      return null;
    }
    try {
      return LocalTime.parse(value.substring(dash + 1).trim(), HH_MM);
    } catch (RuntimeException ex) {
      return null;
    }
  }

  private static boolean isWeekend(LocalDate date) {
    return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
  }
}
