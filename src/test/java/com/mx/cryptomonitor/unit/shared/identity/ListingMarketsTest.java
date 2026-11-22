package com.mx.cryptomonitor.unit.shared.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.mx.cryptomonitor.shared.identity.ListingMarkets;

/** Ubicar el listado de una operación por su bolsa y moneda (ADR-0040 F2). */
class ListingMarketsTest {

  @ParameterizedTest(name = "{0} / {1} -> mercado {2}, MIC {3}")
  @CsvSource(
      nullValues = "-",
      value = {
        // Casos reales de la base local (2026-11-20)
        "NYSE,     USD, US, XNYS", // CRCL comprada en GBM
        "SIC,      USD, US, -", // DriveWealth: etiqueta SIC, ejecuta en EUA en dólares
        "-,        MXN, MM, XMEX", // MELI y NVDA en pesos por GBM = SIC
        "-,        USD, US, -", // dividendos y compras sin bolsa
        // Catálogo
        "NASDAQGS, USD, US, XNAS",
        // Una operación en pesos de un valor de EUA solo pudo hacerse en el SIC
        "NASDAQ,   MXN, MM, XMEX",
        "SIC,      MXN, MM, XMEX",
        "BMV,      -,   MM, XMEX",
        "BIVA,     MXN, MM, XMEX",
        // Londres
        "LSE,      GBP, LN, XLON",
        "-,        GBX, LN, XLON",
        "-,        GBp, LN, XLON",
        "NYSE Arca, USD, US, ARCX",
        // OTC: BMBOY, el ADR de Grupo Bimbo (ADR-0041); en pesos solo pudo ser el SIC
        "OTC,      USD, US, PINX",
        "OTC,      MXN, MM, XMEX",
        // Segmento de Nasdaq tal como lo entrega TwelveData (AAPL, MELI)
        "XNGS,     USD, US, XNAS",
      })
  void locatesTheListing(String exchange, String currency, String market, String mic) {
    assertThat(ListingMarkets.compositeCode(exchange, currency)).contains(market);
    assertThat(ListingMarkets.mic(exchange, currency).orElse(null)).isEqualTo(mic);
  }

  @Test
  void unknownCurrencyWithoutExchangeIsNotLocated() {
    assertThat(ListingMarkets.compositeCode(null, "CNY")).isEmpty();
    assertThat(ListingMarkets.compositeCode(null, null)).isEmpty();
    assertThat(ListingMarkets.mic(" ", "CNY")).isEmpty();
  }

  @Test
  void quoteCurrencyFollowsTheMarketAndLondonHonoursTheOperation() {
    assertThat(ListingMarkets.quoteCurrency("US", "MXN")).contains("USD");
    assertThat(ListingMarkets.quoteCurrency("MM", "USD")).contains("MXN");
    assertThat(ListingMarkets.quoteCurrency("LN", null)).contains("GBX");
    assertThat(ListingMarkets.quoteCurrency("LN", "GBp")).contains("GBX");
    assertThat(ListingMarkets.quoteCurrency("LN", "USD")).contains("USD");
    assertThat(ListingMarkets.quoteCurrency("XX", "USD")).isEmpty();
  }

  @Test
  void primaryMicIsKnownOnlyWhereThereIsASingleExchange() {
    assertThat(ListingMarkets.primaryMic("MM")).contains("XMEX");
    assertThat(ListingMarkets.primaryMic("LN")).contains("XLON");
    assertThat(ListingMarkets.primaryMic("US")).isEmpty();
    assertThat(ListingMarkets.compositeCodeOfMic("xnas")).contains("US");
    assertThat(ListingMarkets.compositeCodeOfMic("OTCM")).isEmpty();
  }
}
