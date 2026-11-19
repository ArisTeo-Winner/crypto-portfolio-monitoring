package com.mx.cryptomonitor.integration.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;
import com.mx.cryptomonitor.marketdata.domain.model.ProviderId;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.coinbase.CoinbaseSpotPriceAdapter;

/**
 * Valida en vivo el contrato de Coinbase {@code /v2/prices/{SYM}-USD/spot} (ADR-0036, protocolo
 * *CredentialsIT del CLAUDE.md). Es público y sin llave, así que no hay credencial que verificar:
 * el test confirma que el endpoint sigue respondiendo, que el JSON conserva {@code data.amount} en
 * USD y que un símbolo inexistente sigue siendo un 404. Requiere red saliente.
 */
class CoinbaseSpotCredentialsIT {

  private static final String BASE_URL = "https://api.coinbase.com";

  @Test
  void spotPriceContractIsStable() {
    CoinbaseSpotPriceAdapter adapter =
        new CoinbaseSpotPriceAdapter(
            WebClient.builder().build(), BASE_URL, Duration.ofSeconds(10), Clock.systemUTC());

    PriceQuote quote = adapter.latest("BTC").block();

    assertThat(quote).as("Coinbase spot no devolvio precio de BTC").isNotNull();
    assertThat(quote.provider()).isEqualTo(ProviderId.COINBASE);
    assertThat(quote.price().currency()).isEqualTo("USD");
    assertThat(quote.price().amount()).as("data.amount no positivo").isPositive();
    assertThat(adapter.latest("ZZZQ").blockOptional())
        .as("Un simbolo inexistente debe leerse como 'no conozco el simbolo' (HTTP 404)")
        .isEmpty();
  }
}
