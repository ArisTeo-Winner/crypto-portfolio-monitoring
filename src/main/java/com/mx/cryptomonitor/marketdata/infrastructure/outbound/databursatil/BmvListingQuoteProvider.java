package com.mx.cryptomonitor.marketdata.infrastructure.outbound.databursatil;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import com.mx.cryptomonitor.marketdata.application.port.out.BmvMarketDataPort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.domain.model.BmvQuote;
import com.mx.cryptomonitor.marketdata.domain.model.BmvSeries;

/**
 * Cotiza listados de la BMV ({@code XMEX}) con DataBursatil, en pesos (ADR-0041).
 *
 * <p>DataBursatil pide la emisora con su serie exacta: {@code BIMBOA} y {@code AMXB} llevan la
 * serie en el ticker, pero las de serie única van con asterisco ({@code WALMEX*}). La búsqueda
 * (TwelveData) entrega el ticker sin asterisco, así que se piden las dos formas en una sola llamada
 * y DataBursatil responde solo la que existe.
 */
public class BmvListingQuoteProvider implements ListingQuoteProvider {

  static final String PROVIDER = "databursatil";
  private static final String MIC = "XMEX";
  private static final String BOLSA = "BMV";
  private static final Duration TIMEOUT = Duration.ofSeconds(10);

  private final BmvMarketDataPort databursatil;
  private final Clock clock;

  public BmvListingQuoteProvider(BmvMarketDataPort databursatil, Clock clock) {
    this.databursatil = databursatil;
    this.clock = clock;
  }

  @Override
  public String providerName() {
    return PROVIDER;
  }

  @Override
  public boolean supports(String mic) {
    return MIC.equalsIgnoreCase(mic);
  }

  @Override
  public Optional<ListingQuote> latest(ListingRef listing) {
    String ticker = listing.ticker();
    Map<String, BmvQuote> quotes =
        databursatil.getQuotes(BmvSeries.candidates(ticker), BOLSA).block(TIMEOUT);
    return BmvSeries.pick(quotes, ticker)
        .flatMap(BmvListingQuoteProvider::lastPrice)
        .map(price -> new ListingQuote(price, "MXN", clock.instant(), PROVIDER));
  }

  // Sin operaciones en el día, el último precio viene en cero y el que vale es el cierre anterior.
  private static Optional<BigDecimal> lastPrice(BmvQuote quote) {
    double price = quote.u() > 0 ? quote.u() : quote.a();
    return price > 0 ? Optional.of(BigDecimal.valueOf(price)) : Optional.empty();
  }
}
