package com.mx.cryptomonitor.statementimport.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Campo "Emisora" de GBM: emisora + serie (ADR-0041). */
class GbmIssuerTest {

  @ParameterizedTest(name = "\"{0}\" -> emisora {1}, serie {2}")
  @CsvSource(
      value = {
        "MELI N|MELI|N", // comprobante real de la compra en el SIC
        "FMTY 14|FMTY|14",
        "NVDA *|NVDA|*",
        "  bimbo   a |BIMBO|A",
        "MELIN|MELIN|''",
        "IVVPESO ISHRS|IVVPESO|ISHRS",
      },
      delimiter = '|',
      emptyValue = "")
  void splitsTheIssuerFromItsSeries(String text, String emisora, String series) {
    assertThat(GbmIssuer.parse(text)).isEqualTo(new GbmIssuer(emisora, series));
  }

  /** El símbolo de la posición es el ticker de la BMV del comprobante (ADR-0032 D1). */
  @ParameterizedTest(name = "\"{0}\" -> {1}")
  @CsvSource(
      value = {
        "MELI N|MELIN", // SIC con serie: se respeta el comprobante, no se traduce a MELI
        "NVDA *|NVDA", // serie única / SIC: el * no es parte del ticker
        "WALMEX *|WALMEX",
        "FMTY 14|FMTY14",
        "BIMBO A|BIMBOA",
        "MELIN|MELIN",
      },
      delimiter = '|')
  void positionSymbolIsTheBmvBoardKey(String text, String symbol) {
    assertThat(GbmIssuer.parse(text).positionSymbol()).isEqualTo(symbol);
  }
}
