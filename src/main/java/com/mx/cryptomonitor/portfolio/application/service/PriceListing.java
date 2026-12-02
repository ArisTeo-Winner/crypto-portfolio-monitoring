package com.mx.cryptomonitor.portfolio.application.service;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;

/**
 * De qué mercado se toman los cierres de una posición (ADR-0034 R1): {@code US} en dólares o {@code
 * MX} (BMV) en pesos. NVDA comprada en NASDAQ y NVDA* del SIC son series distintas.
 *
 * @param mic bolsa para el precio de hoy: XMEX en México; null en EUA, que cotiza por ticker
 */
public record PriceListing(String market, String symbol, String currency, String mic) {

  public static final String US = "US";
  public static final String MX = "MX";
  private static final Set<AssetType> PRICED = Set.of(AssetType.STOCK, AssetType.ETF);
  // El símbolo viaja a la URL de proveedores que llevan la llave del servidor: solo forma de ticker
  // (BIMBOA, BRK.B, NVDA* del SIC).
  private static final Pattern TICKER = Pattern.compile("^[A-Z0-9][A-Z0-9.-]{0,19}[*]?$");

  /**
   * Solo si todas sus compras y ventas son del mismo mercado; si el símbolo se compró en las dos
   * bolsas, la gráfica sigue como antes, sin almacén.
   */
  public static Optional<PriceListing> of(
      String symbol, AssetType assetType, List<PortfolioTransactionSnapshot> snapshots) {
    Optional<String> ticker = tickerOf(symbol, assetType);
    if (ticker.isEmpty()) {
      return Optional.empty();
    }
    List<String> markets =
        snapshots.stream()
            .filter(s -> !"DIVIDEND".equalsIgnoreCase(s.transactionType()))
            .map(s -> marketOf(s.mic(), s.currency()))
            .distinct()
            .toList();
    if (markets.size() != 1 || markets.getFirst() == null) {
      return Optional.empty();
    }
    return Optional.of(listing(markets.getFirst(), ticker.get()));
  }

  /**
   * El mercado de una sola compra (precarga, ADR-0034 D11). El almacén guarda datos de mercado y no
   * del usuario: si el símbolo también se compró en la otra bolsa, esa serie se carga aparte.
   */
  public static Optional<PriceListing> ofPurchase(
      String symbol, AssetType assetType, String mic, String currency) {
    Optional<String> ticker = tickerOf(symbol, assetType);
    String market = marketOf(mic, currency);
    if (ticker.isEmpty() || market == null) {
      return Optional.empty();
    }
    return Optional.of(listing(market, ticker.get()));
  }

  /** El ticker sin el asterisco del SIC, que es el que conocen los splits. */
  public String baseTicker() {
    return symbol.endsWith("*") ? symbol.substring(0, symbol.length() - 1) : symbol;
  }

  private static Optional<String> tickerOf(String symbol, AssetType assetType) {
    if (symbol == null || symbol.isBlank() || !PRICED.contains(assetType)) {
      return Optional.empty();
    }
    String ticker = symbol.trim().toUpperCase(Locale.ROOT);
    return TICKER.matcher(ticker).matches() ? Optional.of(ticker) : Optional.empty();
  }

  private static PriceListing listing(String market, String ticker) {
    return MX.equals(market)
        ? new PriceListing(MX, ticker, "MXN", "XMEX")
        : new PriceListing(US, ticker, "USD", null);
  }

  private static String marketOf(String rawMic, String rawCurrency) {
    String mic = rawMic == null ? "" : rawMic.trim().toUpperCase(Locale.ROOT);
    if ("XMEX".equals(mic)) {
      return MX;
    }
    if ("XLON".equals(mic)) {
      return null;
    }
    String currency = rawCurrency == null ? "" : rawCurrency.trim();
    return currency.isEmpty() || "USD".equalsIgnoreCase(currency) ? US : null;
  }
}
