package com.mx.cryptomonitor.marketdata.application.port.out;

import java.util.Optional;

import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;

/**
 * Un proveedor que cotiza listados fuera de EUA (ADR-0040 F3). Cada uno arma su propio formato a
 * partir de la bolsa (EODHD {@code SYNT.LSE}, AlphaVantage {@code SYNT.LON}) y entrega el precio ya
 * en moneda de liquidación.
 */
public interface ListingQuoteProvider {

  String providerName();

  boolean supports(String mic);

  Optional<ListingQuote> latest(ListingRef listing);
}
