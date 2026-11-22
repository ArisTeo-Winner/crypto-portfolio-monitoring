package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.domain.exception.TwelveDataException;
import com.mx.cryptomonitor.marketdata.domain.exception.TwelveDataInvalidSymbolException;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.QuoteFreshness;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.twelvedata.TwelveDataAdapter;

/**
 * Contrato de TwelveData {@code /quote} contra la API real (ADR-0040 F3): trae {@code close} y
 * {@code datetime}, y un símbolo fuera del plan responde 404 "available starting with the Grow
 * plan", que no debe tratarse como símbolo inexistente. Dos créditos de los 800 diarios. Se omite
 * si falta TWELVEDATA_API_KEY.
 */
class TwelveDataQuoteCredentialsIT {

  private TwelveDataAdapter adapter;

  @BeforeEach
  void setUp() {
    String apiKey = System.getenv("TWELVEDATA_API_KEY");
    Assumptions.assumeTrue(StringUtils.hasText(apiKey), "TWELVEDATA_API_KEY no esta configurada");
    String baseUrl =
        System.getenv().getOrDefault("API_TWELVEDATA_BASE_URL", "https://api.twelvedata.com");
    adapter =
        new TwelveDataAdapter(
            WebClient.builder().build(),
            baseUrl,
            apiKey,
            QuoteFreshness.of(Clock.systemUTC(), Duration.ofDays(10)));
  }

  @Test
  void usQuoteHasAFreshClose() {
    assertThat(adapter.getLatest("AAPL"))
        .as("TwelveData /quote sin close fresco para AAPL: contrato cambiado o llave invalida")
        .isPresent();
  }

  @Test
  void listingOutsideThePlanIsNotAnUnknownSymbol() {
    assertThatThrownBy(() -> adapter.getLatest("SYNT:LSE"))
        .isInstanceOf(TwelveDataException.class)
        .isNotInstanceOf(TwelveDataInvalidSymbolException.class);
  }
}
