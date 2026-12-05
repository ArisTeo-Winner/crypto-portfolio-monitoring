package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Objects;

/**
 * Contexto ya validado para resolver términos. {@code region} (ISO-3166 alfa-2) y {@code
 * assetClass} pueden ser {@code null}: entonces solo aplican variantes sin ese eje.
 */
public record TermContext(
    TermLocale locale,
    String region,
    TermDomain domain,
    TermAssetClass assetClass,
    InvestorLevel level) {

  public TermContext {
    Objects.requireNonNull(locale, "locale");
    Objects.requireNonNull(domain, "domain");
    Objects.requireNonNull(level, "level");
  }
}
