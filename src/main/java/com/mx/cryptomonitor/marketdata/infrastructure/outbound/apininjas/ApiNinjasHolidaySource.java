package com.mx.cryptomonitor.marketdata.infrastructure.outbound.apininjas;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.application.port.out.HolidayCalendarSource;
import com.mx.cryptomonitor.marketdata.application.port.out.HolidaySnapshot;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

/**
 * Calendario de país de API Ninjas ({@code GET /v2/holidays?country=MX}) como testigo de la BMV
 * (ADR-0042 D1, F4). La BMV cierra los días inhábiles bancarios de la CNBV, no solo los festivos de
 * ley; por eso cuentan juntos {@code PUBLIC_HOLIDAY} y {@code BANK_HOLIDAY}, que en 2026 coinciden
 * 11 de 11 con el portal de la BMV. El resto de los tipos (observancias, religiosos, etc.) se
 * descarta.
 *
 * <ul>
 *   <li>Solo afirma cierres: que una fecha no venga no prueba que hubo sesión.
 *   <li>El plan gratis solo da el año en curso: para otros años no llama y no cubre nada.
 *   <li>No sirve para EUA: el calendario federal no coincide con la bolsa (Viernes Santo cierra sin
 *       ser festivo federal; Columbus Day y Veterans Day abre).
 *   <li>La llave viaja en el header {@code X-Api-Key}, nunca en la URL ni en logs.
 * </ul>
 */
@Component
public class ApiNinjasHolidaySource implements HolidayCalendarSource {

  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final Set<String> BMV_CLOSING_TYPES = Set.of("PUBLIC_HOLIDAY", "BANK_HOLIDAY");
  private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_TYPE =
      new ParameterizedTypeReference<>() {};

  private final WebClient webClient;
  private final String apiKey;
  private final Clock clock;

  public ApiNinjasHolidaySource(
      WebClient.Builder builder,
      @Value("${api-ninjas.base-url:https://api.api-ninjas.com}") String baseUrl,
      @Value("${api-ninjas.api-key:}") String apiKey,
      Clock clock) {
    this.webClient = builder.baseUrl(baseUrl.replaceAll("/$", "")).build();
    this.apiKey = apiKey;
    this.clock = clock;
  }

  @Override
  public HolidaySource source() {
    return HolidaySource.API_NINJAS;
  }

  @Override
  public SourceKind kind() {
    return SourceKind.COUNTRY_CALENDAR;
  }

  @Override
  public boolean supports(Market market) {
    return country(market).isPresent();
  }

  @Override
  public HolidaySnapshot observe(Market market, LocalDate from, LocalDate to) {
    Optional<String> country = country(market);
    LocalDate yearStart = LocalDate.now(clock.withZone(market.zone())).withDayOfYear(1);
    LocalDate yearEnd = yearStart.withMonth(12).withDayOfMonth(31);
    if (!StringUtils.hasText(apiKey)
        || country.isEmpty()
        || from.isAfter(yearEnd)
        || to.isBefore(yearStart)) {
      return HolidaySnapshot.nothingCovered();
    }
    List<Map<String, Object>> rows =
        webClient
            .get()
            .uri(uri -> uri.path("/v2/holidays").queryParam("country", country.get()).build())
            .header("X-Api-Key", apiKey)
            .retrieve()
            .bodyToMono(LIST_TYPE)
            .timeout(TIMEOUT)
            .block();
    return HolidaySnapshot.withinPublishedWindow(
        from, to, yearStart, yearEnd, parse(market, rows, yearStart.getYear()));
  }

  /** Visible para pruebas: solo festivos oficiales y bancarios del año, entre semana. */
  public static List<HolidayObservation> parse(
      Market market, List<Map<String, Object>> rows, int year) {
    if (rows == null) {
      return List.of();
    }
    List<HolidayObservation> observations = new ArrayList<>();
    for (Map<String, Object> row : rows) {
      String type =
          row.get("type") == null ? "" : String.valueOf(row.get("type")).toUpperCase(Locale.ROOT);
      if (!BMV_CLOSING_TYPES.contains(type)) {
        continue;
      }
      LocalDate date;
      try {
        date = LocalDate.parse(String.valueOf(row.get("date")));
      } catch (RuntimeException ex) {
        continue;
      }
      if (date.getYear() != year
          || date.getDayOfWeek() == DayOfWeek.SATURDAY
          || date.getDayOfWeek() == DayOfWeek.SUNDAY) {
        continue;
      }
      String name = row.get("name") == null ? null : String.valueOf(row.get("name"));
      observations.add(HolidayObservation.closed(market, date, HolidaySource.API_NINJAS, name));
    }
    return observations;
  }

  // Londres (GB) entra con ADR-0040 F4b, filtrando los festivos que solo aplican a Escocia o
  // Irlanda del Norte; hoy el modelo no tiene ese mercado.
  private static Optional<String> country(Market market) {
    return market == Market.MX_BMV ? Optional.of("MX") : Optional.empty();
  }
}
