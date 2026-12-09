package com.mx.cryptomonitor.terminology.application.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.terminology.domain.exception.InvalidTerminologyContextException;
import com.mx.cryptomonitor.terminology.domain.model.InvestorLevel;
import com.mx.cryptomonitor.terminology.domain.model.TermAssetClass;
import com.mx.cryptomonitor.terminology.domain.model.TermContext;
import com.mx.cryptomonitor.terminology.domain.model.TermDomain;
import com.mx.cryptomonitor.terminology.domain.model.TermLocale;

/**
 * Valida la query de {@code GET /api/v1/terminology} (FDR-01). Es estricta a propósito: un
 * parámetro desconocido, repetido o inválido es un 400, nunca un paquete vacío, y una región en
 * minúsculas se rechaza para que cada contexto tenga una sola URL de caché (ADR-0049 D4).
 */
@Component
public class TerminologyContextParser {

  private static final Set<String> ALLOWED =
      Set.of("locale", "region", "domain", "assetClass", "level");
  private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,39}$");
  private static final Pattern REGION = Pattern.compile("^[A-Z]{2}$");
  private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());

  /** Parámetros que acepta la query; el contrato OpenAPI debe declarar exactamente estos. */
  public static Set<String> allowedParameters() {
    return ALLOWED;
  }

  public TermContext parse(Map<String, String[]> parameters) {
    List<String> errors = new ArrayList<>();
    parameters.forEach(
        (name, values) -> {
          if (!ALLOWED.contains(name)) {
            errors.add("Parámetro no permitido: " + displayName(name));
          } else if (values.length > 1) {
            errors.add("Parámetro repetido: " + name);
          }
        });

    TermLocale locale =
        required(parameters, "locale", TermLocale::fromWire, "locale debe ser es o en", errors);
    TermDomain domain =
        required(
            parameters,
            "domain",
            TermDomain::fromWire,
            "domain debe ser portfolio, transactions o reporting",
            errors);
    String region =
        optional(
            parameters,
            "region",
            this::region,
            "region debe ser un código ISO-3166 alfa-2 en mayúsculas",
            errors);
    TermAssetClass assetClass =
        optional(
            parameters,
            "assetClass",
            TermAssetClass::fromWire,
            "assetClass debe ser crypto, equity, etf o fixedIncome",
            errors);
    InvestorLevel level =
        optional(
            parameters,
            "level",
            value -> InvestorLevel.fromWire(value).filter(InvestorLevel.DEFAULT::equals),
            "level solo admite default en v1",
            errors);

    if (!errors.isEmpty()) {
      throw new InvalidTerminologyContextException(errors);
    }
    return new TermContext(
        locale, region, domain, assetClass, level == null ? InvestorLevel.DEFAULT : level);
  }

  private Optional<String> region(String value) {
    return REGION.matcher(value).matches() && ISO_COUNTRIES.contains(value)
        ? Optional.of(value)
        : Optional.empty();
  }

  private static <T> T required(
      Map<String, String[]> parameters,
      String name,
      Function<String, Optional<T>> parser,
      String message,
      List<String> errors) {
    String value = first(parameters, name);
    if (value == null || value.isBlank()) {
      errors.add("Falta el parámetro " + name + ": " + message);
      return null;
    }
    return parse(value, parser, message, errors);
  }

  /** Vacío equivale a ausente: el BFF puede mandar {@code region=} cuando no hay región. */
  private static <T> T optional(
      Map<String, String[]> parameters,
      String name,
      Function<String, Optional<T>> parser,
      String message,
      List<String> errors) {
    String value = first(parameters, name);
    if (value == null || value.isBlank()) {
      return null;
    }
    return parse(value, parser, message, errors);
  }

  private static <T> T parse(
      String value, Function<String, Optional<T>> parser, String message, List<String> errors) {
    Optional<T> parsed = parser.apply(value);
    if (parsed.isEmpty()) {
      errors.add(message);
    }
    return parsed.orElse(null);
  }

  private static String first(Map<String, String[]> parameters, String name) {
    String[] values = parameters.get(name);
    return values == null || values.length == 0 ? null : values[0];
  }

  // No se devuelve un nombre arbitrario al cliente: podría usarse para reflejar contenido.
  private static String displayName(String name) {
    return SAFE_NAME.matcher(name).matches() ? name : "(nombre inválido)";
  }
}
