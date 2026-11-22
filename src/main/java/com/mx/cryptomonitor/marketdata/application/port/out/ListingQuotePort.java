package com.mx.cryptomonitor.marketdata.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

/**
 * Precio actual de un listado: ticker + bolsa (ADR-0040 F3). A diferencia de {@link
 * MarketDataProvider#getLatest(String)}, que solo conoce el ticker y cotiza en EUA, aquí la bolsa
 * decide a qué proveedores se pregunta y con qué formato.
 *
 * <p>El precio sale siempre en la moneda de liquidación: un listado de Londres que cotiza en
 * peniques (GBX) se entrega en libras (GBP).
 */
public interface ListingQuotePort {

  Optional<ListingQuote> latest(ListingRef listing);

  /**
   * @return true si la bolsa tiene su propia cadena de proveedores; false si se cotiza con la
   *     cadena de EUA por ticker (EUA, y por ahora el SIC)
   */
  boolean routes(String mic);

  /**
   * @param mic bolsa del listado ({@code XLON}); null o de EUA = cadena de EUA
   * @param quoteCurrency moneda en que cotiza el listado ({@code GBX}); null = la del mercado
   */
  record ListingRef(String ticker, String mic, String quoteCurrency) {}

  /**
   * @param currency moneda de liquidación del precio ({@code GBP}, {@code USD})
   */
  record ListingQuote(BigDecimal price, String currency, Instant fetchedAt, String provider) {}
}
