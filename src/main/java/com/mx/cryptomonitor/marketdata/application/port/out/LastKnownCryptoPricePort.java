package com.mx.cryptomonitor.marketdata.application.port.out;

import java.util.Optional;

import com.mx.cryptomonitor.marketdata.domain.model.PriceQuote;

/**
 * Último precio de cripto que entregó un proveedor (ADR-0036), para servirlo si fallan todos. Es de
 * mejor esfuerzo: una falla del almacén se comporta como "no hay dato".
 */
public interface LastKnownCryptoPricePort {

  Optional<PriceQuote> find(String symbol);

  void save(PriceQuote quote);
}
