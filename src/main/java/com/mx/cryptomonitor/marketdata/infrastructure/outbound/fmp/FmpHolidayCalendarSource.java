package com.mx.cryptomonitor.marketdata.infrastructure.outbound.fmp;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

import lombok.extern.slf4j.Slf4j;

/**
 * Festivos por bolsa de Financial Modeling Prep ({@code GET /stable/holidays-by-exchange}, ADR-0042
 * D1). Comportamiento verificado en vivo el 2026-11-26 que este adaptador absorbe:
 *
 * <ul>
 *   <li>Usa códigos propios ({@code MEX}, {@code NYSE}); el código MIC ({@code XMEX}) da 400.
 *   <li>Sin {@code from}/{@code to} solo devuelve los últimos 12 meses, sin festivos futuros: el
 *       rango se envía siempre.
 *   <li>{@code from} excluye su propio día y {@code to} lo incluye: se pide desde un día antes.
 *   <li>El esquema cambia por bolsa: MEX trae {@code isClosed: true}; NYSE marca el medio día con
 *       {@code isClosed: null}, {@code isFullyClosed: false} y {@code adjCloseTime: "13:00"}.
 *   <li>Incluye feriados que caen en fin de semana: no son cierres de sesión.
 * </ul>
 *
 * <p>Solo afirma cierres: que una fecha no venga no prueba que hubo sesión (su histórico de la BMV
 * empieza en 2012-09). El {@code apikey} viaja en la URL, que nunca se loguea.
 */
@Component
@Slf4j
public class FmpHolidayCalendarSource implements HolidayCalendarSource {

  private static final Duration TIMEOUT = Duration.ofSeconds(15);
  private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_TYPE =
      new ParameterizedTypeReference<>() {};

  private final WebClient webClient;
  private final String apiKey;

  public FmpHolidayCalendarSource(
      WebClient.Builder builder,
      @Value("${fmp.base-url:https://financialmodelingprep.com}") String baseUrl,
      @Value("${fmp.api-key:}") String apiKey) {
    this.webClient = builder.baseUrl(baseUrl.replaceAll("/$", "")).build();
    this.apiKey = apiKey;
  }

  @Override
  public HolidaySource source() {
    return HolidaySource.FMP;
  }

  @Override
  public SourceKind kind() {
    return SourceKind.EXCHANGE_PROVIDER;
  }

  @Override
  public boolean supports(Market market) {
    return exchangeCode(market).isPresent();
  }

  @Override
  public HolidaySnapshot observe(Market market, LocalDate from, LocalDate to) {
    Optional<String> exchange = exchangeCode(market);
    if (!StringUtils.hasText(apiKey) || exchange.isEmpty() || from.isAfter(to)) {
      return HolidaySnapshot.nothingCovered();
    }
    List<Map<String, Object>> rows =
        webClient
            .get()
            .uri(
                uri ->
                    uri.path("/stable/holidays-by-exchange")
                        .queryParam("exchange", exchange.get())
                        .queryParam("from", from.minusDays(1))
                        .queryParam("to", to)
                        .queryParam("apikey", apiKey)
                        .build())
            .retrieve()
            .bodyToMono(LIST_TYPE)
            .timeout(TIMEOUT)
            .block();
    return new HolidaySnapshot(from, to, parse(market, rows, from, to));
  }

  /** Visible para pruebas: normaliza las variantes del esquema y recorta al rango pedido. */
  public static List<HolidayObservation> parse(
      Market market, List<Map<String, Object>> rows, LocalDate from, LocalDate to) {
    if (rows == null) {
      return List.of();
    }
    List<HolidayObservation> observations = new ArrayList<>();
    for (Map<String, Object> row : rows) {
      LocalDate date = parseDate(row.get("date"));
      if (date == null || date.isBefore(from) || date.isAfter(to) || isWeekend(date)) {
        continue;
      }
      String name = truncate(text(row.get("name")));
      LocalTime earlyClose = parseTime(row.get("adjCloseTime"));
      if (earlyClose != null && !Boolean.TRUE.equals(row.get("isFullyClosed"))) {
        observations.add(
            new HolidayObservation(
                market, date, HolidaySource.FMP, HolidayVerdict.EARLY_CLOSE, earlyClose, name));
      } else if (Boolean.TRUE.equals(row.get("isClosed"))
          || Boolean.TRUE.equals(row.get("isFullyClosed"))) {
        observations.add(HolidayObservation.closed(market, date, HolidaySource.FMP, name));
      }
    }
    return observations;
  }

  private static Optional<String> exchangeCode(Market market) {
    return switch (market) {
      case MX_BMV -> Optional.of("MEX");
      case US_EQUITY -> Optional.of("NYSE");
    };
  }

  private static boolean isWeekend(LocalDate date) {
    return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
  }

  private static String text(Object value) {
    return value == null ? null : String.valueOf(value).trim();
  }

  private static LocalDate parseDate(Object value) {
    String raw = text(value);
    if (!StringUtils.hasText(raw)) {
      return null;
    }
    try {
      return LocalDate.parse(raw);
    } catch (RuntimeException ex) {
      return null;
    }
  }

  private static LocalTime parseTime(Object value) {
    String raw = text(value);
    if (!StringUtils.hasText(raw) || "null".equalsIgnoreCase(raw)) {
      return null;
    }
    try {
      return LocalTime.parse(raw);
    } catch (RuntimeException ex) {
      log.debug("Hora de cierre anticipado de FMP sin formato HH:mm: {}", raw);
      return null;
    }
  }

  private static String truncate(String name) {
    if (name == null) {
      return null;
    }
    return name.length() > 80 ? name.substring(0, 80) : name;
  }
}
