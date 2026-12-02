package com.mx.cryptomonitor.ratebook.application.service;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;

/**
 * Dominios oficiales aceptados como fuente de cada ámbito (ADR-0047 D4). Una URL de un artículo de
 * terceros (por ejemplo, un blog comparativo) se rechaza: la evidencia es del broker o de la
 * autoridad.
 *
 * <p>Un broker nuevo se habilita con {@code ratebook.source-domains.extra}, en formato {@code
 * SCOPE=dominio1|dominio2;SCOPE2=dominio}.
 */
@Component
public class RatebookSourcePolicy {

  private static final Set<String> TAX_DOMAINS =
      Set.of("dof.gob.mx", "sat.gob.mx", "diputados.gob.mx", "gob.mx", "irs.gov", "treasury.gov");

  private static final Map<String, Set<String>> BROKER_DOMAINS =
      Map.of(
          "GBM", Set.of("gbm.com", "gbm.com.mx"),
          "ACTINVER_TRADE", Set.of("actinver.com", "actinver.com.mx", "bursanet.com.mx"),
          "IBKR", Set.of("interactivebrokers.com", "interactivebrokers.co.uk", "ibkr.com"),
          "BITSO", Set.of("bitso.com"),
          "DRIVEWEALTH", Set.of("drivewealth.com"));

  private final Map<String, Set<String>> extra;

  public RatebookSourcePolicy(@Value("${ratebook.source-domains.extra:}") String extraDomains) {
    this.extra = parse(extraDomains);
  }

  public Set<String> domainsFor(RatebookKind kind, String scope) {
    if (kind == RatebookKind.TAX_RULES) {
      return TAX_DOMAINS;
    }
    Set<String> configured = extra.get(scope);
    if (configured != null) {
      return configured;
    }
    return BROKER_DOMAINS.getOrDefault(scope, Set.of());
  }

  private static Map<String, Set<String>> parse(String raw) {
    Map<String, Set<String>> result = new LinkedHashMap<>();
    if (raw == null || raw.isBlank()) {
      return result;
    }
    for (String entry : raw.split(";")) {
      String[] parts = entry.split("=", 2);
      if (parts.length == 2 && !parts[0].isBlank()) {
        result.put(
            parts[0].trim().toUpperCase(Locale.ROOT),
            Arrays.stream(parts[1].split("\\|"))
                .map(d -> d.trim().toLowerCase(Locale.ROOT))
                .filter(d -> !d.isEmpty())
                .collect(Collectors.toUnmodifiableSet()));
      }
    }
    return result;
  }
}
