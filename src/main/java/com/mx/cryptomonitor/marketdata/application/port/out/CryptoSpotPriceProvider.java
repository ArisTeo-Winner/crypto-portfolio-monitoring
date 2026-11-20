package com.mx.cryptomonitor.marketdata.application.port.out;

import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;

import reactor.core.publisher.Mono;

/**
 * Una fuente del precio actual de una cripto en USD (ADR-0036). Un {@code Mono} vacío significa
 * "este proveedor no conoce el símbolo"; un error, que el proveedor falló.
 */
public interface CryptoSpotPriceProvider {

  String providerName();

  Mono<PriceQuote> latest(String symbol);
}
