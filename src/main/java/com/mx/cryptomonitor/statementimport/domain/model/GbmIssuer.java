package com.mx.cryptomonitor.statementimport.domain.model;

import java.util.Arrays;
import java.util.Locale;

/**
 * Campo "Emisora" de GBM separado en emisora y serie: {@code MELI N}, {@code FMTY 14}, {@code NVDA
 * *}. La serie es la última palabra; sin ella (una sola palabra), la serie queda vacía.
 */
public record GbmIssuer(String emisora, String series) {

  public static GbmIssuer parse(String text) {
    String[] tokens = text.trim().toUpperCase(Locale.ROOT).split("\\s+");
    if (tokens.length < 2) {
      return new GbmIssuer(tokens[0], "");
    }
    return new GbmIssuer(
        String.join("", Arrays.copyOf(tokens, tokens.length - 1)), tokens[tokens.length - 1]);
  }

  /**
   * Símbolo de la posición = clave de pizarra de la BMV, la misma que muestran el buscador y
   * DataBursatil (ADR-0032 D1): emisora + serie ({@code MELIN}, {@code FMTY14}, {@code BIMBOA}). La
   * serie {@code *} (serie única o SIC) no forma parte del ticker: {@code NVDA *} → {@code NVDA}.
   */
  public String positionSymbol() {
    return series.isEmpty() || "*".equals(series) ? emisora : emisora + series;
  }
}
