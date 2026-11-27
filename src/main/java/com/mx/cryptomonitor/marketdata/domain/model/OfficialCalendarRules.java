package com.mx.cryptomonitor.marketdata.domain.model;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationValidationException;

/**
 * Reglas de lo que un administrador puede capturar en el calendario (ADR-0043 D4). Puro: sin I/O.
 * Las URLs de evidencia solo se guardan como referencia; el backend nunca las descarga.
 */
public final class OfficialCalendarRules {

  static final int MAX_HOLIDAYS = 40;
  static final int MAX_TEXT = 500;
  private static final Pattern NAME = Pattern.compile("^[\\p{L}\\p{N} .,'()\\-]{1,120}$");
  private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");
  private static final Map<Market, Set<String>> ALLOWED_HOSTS =
      Map.of(Market.MX_BMV, Set.of("bmv.com.mx"), Market.US_EQUITY, Set.of("nyse.com"));
  // Solo la BMV tiene fuente oficial en el modelo (HolidaySource.BMV_OFFICIAL).
  private static final Set<Market> PUBLISHABLE = Set.of(Market.MX_BMV);

  private OfficialCalendarRules() {}

  /** Valida un borrador del año {@code year}; lanza con todas las violaciones juntas. */
  public static void validateDraft(
      Market market, int year, OfficialCalendarDraft draft, LocalDate today) {
    List<String> errors = new ArrayList<>();
    if (!PUBLISHABLE.contains(market)) {
      errors.add("El mercado " + market + " no tiene calendario oficial publicable");
    }
    if (year < today.getYear() - 1 || year > today.getYear() + 2) {
      errors.add(
          "El año debe estar entre "
              + (today.getYear() - 1)
              + " y "
              + (today.getYear() + 2)
              + "; fechas anteriores van como ajuste de un día");
    }
    checkUrl(market, draft.sourceUrl(), "sourceUrl", errors);
    if (draft.sourceCapturedAt() == null || draft.sourceCapturedAt().isAfter(today)) {
      errors.add("sourceCapturedAt es obligatoria y no puede ser futura");
    }
    if (draft.evidenceSha256() != null && !SHA256.matcher(draft.evidenceSha256()).matches()) {
      errors.add("evidenceSha256 debe ser SHA-256 en hexadecimal minúsculo (64 caracteres)");
    }
    checkFreeText(draft.notes(), "notes", false, errors);
    List<OfficialCalendarDraft.Day> days = draft.holidays();
    if (days.isEmpty() || days.size() > MAX_HOLIDAYS) {
      errors.add("Se esperan entre 1 y " + MAX_HOLIDAYS + " días");
    }
    Set<LocalDate> seen = new HashSet<>();
    for (OfficialCalendarDraft.Day day : days) {
      if (day.date() == null) {
        errors.add("Hay un día sin fecha");
        continue;
      }
      if (day.date().getYear() != year) {
        errors.add(day.date() + " no pertenece a " + year);
      }
      if (!seen.add(day.date())) {
        errors.add(day.date() + " está repetida");
      }
      if (day.name() == null || !NAME.matcher(day.name()).matches()) {
        errors.add(day.date() + ": el nombre admite letras, números, espacios y .,'-() (1-120)");
      }
      checkEarlyClose(market, day.earlyClose(), day.date().toString(), errors);
    }
    throwIfAny(errors);
  }

  /** Valida un ajuste de un día (ADR-0043 D2). */
  public static void validateOverride(
      Market market,
      LocalDate date,
      HolidayVerdict verdict,
      LocalTime earlyClose,
      String reason,
      String evidenceUrl,
      LocalDate today) {
    List<String> errors = new ArrayList<>();
    if (date == null
        || date.isBefore(LocalDate.of(2006, 1, 1))
        || date.isAfter(LocalDate.of(today.getYear() + 2, 12, 31))) {
      errors.add("La fecha debe estar entre 2006-01-01 y el fin de " + (today.getYear() + 2));
    } else if (date.getDayOfWeek().getValue() >= 6) {
      errors.add(date + " cae en fin de semana: no hay sesión que ajustar");
    }
    if (verdict == null) {
      errors.add("verdict es obligatorio (CLOSED, EARLY_CLOSE u OPEN)");
    } else if (verdict == HolidayVerdict.EARLY_CLOSE && earlyClose == null) {
      errors.add("EARLY_CLOSE requiere earlyClose");
    } else if (verdict != HolidayVerdict.EARLY_CLOSE && earlyClose != null) {
      errors.add("earlyClose solo aplica a EARLY_CLOSE");
    }
    checkEarlyClose(market, earlyClose, "earlyClose", errors);
    checkFreeText(reason, "reason", true, errors);
    checkUrl(market, evidenceUrl, "evidenceUrl", errors);
    throwIfAny(errors);
  }

  /** Motivo obligatorio de un retiro o revocación. */
  public static void validateReason(String reason) {
    List<String> errors = new ArrayList<>();
    checkFreeText(reason, "reason", true, errors);
    throwIfAny(errors);
  }

  private static void checkEarlyClose(
      Market market, LocalTime earlyClose, String field, List<String> errors) {
    if (earlyClose == null) {
      return;
    }
    if (market == Market.MX_BMV) {
      errors.add(field + ": la BMV no tiene sesiones de medio día");
    } else if (!earlyClose.isAfter(market.regularOpen())
        || !earlyClose.isBefore(market.regularClose())) {
      errors.add(field + ": el cierre anticipado debe caer dentro de la sesión regular");
    }
  }

  private static void checkUrl(Market market, String url, String field, List<String> errors) {
    if (url == null || url.isBlank() || url.length() > 512) {
      errors.add(field + " es obligatoria (máximo 512 caracteres)");
      return;
    }
    try {
      URI uri = URI.create(url.trim());
      String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
      boolean allowed =
          ALLOWED_HOSTS.getOrDefault(market, Set.of()).stream()
              .anyMatch(h -> host.equals(h) || host.endsWith("." + h));
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null || !allowed) {
        errors.add(
            field
                + " debe ser https y del sitio oficial ("
                + String.join(", ", ALLOWED_HOSTS.getOrDefault(market, Set.of()))
                + ")");
      }
    } catch (IllegalArgumentException ex) {
      errors.add(field + " no es una URL válida");
    }
  }

  private static void checkFreeText(
      String text, String field, boolean required, List<String> errors) {
    if (text == null || text.isBlank()) {
      if (required) {
        errors.add(field + " es obligatorio");
      }
      return;
    }
    if (text.length() > MAX_TEXT || text.indexOf('<') >= 0 || text.indexOf('>') >= 0) {
      errors.add(field + ": máximo " + MAX_TEXT + " caracteres y sin '<' ni '>'");
    }
  }

  private static void throwIfAny(List<String> errors) {
    if (!errors.isEmpty()) {
      throw new CalendarPublicationValidationException(errors);
    }
  }
}
