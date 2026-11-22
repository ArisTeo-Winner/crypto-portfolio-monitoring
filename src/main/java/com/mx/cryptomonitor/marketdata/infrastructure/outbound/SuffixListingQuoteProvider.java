package com.mx.cryptomonitor.marketdata.infrastructure.outbound;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuoteProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.StockQuoteProvider;
import com.mx.cryptomonitor.marketdata.domain.model.QuoteCurrencyScale;

/**
 * Cotiza listados fuera de EUA con un proveedor que identifica la bolsa por sufijo del ticker
 * (ADR-0040 F3): EODHD {@code SYNT.LSE}, AlphaVantage {@code SYNT.LON}. Reutiliza la consulta del
 * proveedor, con sus errores y su filtro de antigüedad (F0), y agrega dos cosas: el formato por
 * bolsa, que viene de configuración, y la escala de la moneda de cotización (GBX → GBP).
 *
 * <p>El proveedor no dice en qué moneda cotiza; la da el listado ({@link
 * ListingRef#quoteCurrency}).
 */
public class SuffixListingQuoteProvider implements ListingQuoteProvider {

  private final StockQuoteProvider delegate;
  private final Map<String, String> suffixByMic;
  private final Clock clock;

  /**
   * @param suffixByMic bolsa → sufijo del proveedor, p. ej. {@code XLON → LSE}
   */
  public SuffixListingQuoteProvider(
      StockQuoteProvider delegate, Map<String, String> suffixByMic, Clock clock) {
    this.delegate = delegate;
    this.suffixByMic = Map.copyOf(suffixByMic);
    this.clock = clock;
  }

  @Override
  public String providerName() {
    return delegate.providerName();
  }

  @Override
  public boolean supports(String mic) {
    return mic != null && suffixByMic.containsKey(mic.toUpperCase(Locale.ROOT));
  }

  @Override
  public Optional<ListingQuote> latest(ListingRef listing) {
    String suffix = suffixByMic.get(listing.mic().toUpperCase(Locale.ROOT));
    if (suffix == null) {
      return Optional.empty();
    }
    String providerSymbol = listing.ticker() + "." + suffix;
    Optional<BigDecimal> raw = delegate.getLatest(providerSymbol);
    return raw.filter(price -> price.signum() > 0)
        .map(
            price ->
                new ListingQuote(
                    QuoteCurrencyScale.toSettlement(price, listing.quoteCurrency()),
                    QuoteCurrencyScale.settlementCurrency(listing.quoteCurrency()),
                    clock.instant(),
                    providerName()));
  }
}
