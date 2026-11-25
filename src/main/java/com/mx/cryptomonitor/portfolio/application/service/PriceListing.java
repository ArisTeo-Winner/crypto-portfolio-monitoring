package com.mx.cryptomonitor.portfolio.application.service;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;

/**
 * De qué mercado se toman los cierres de una posición (ADR-0034 R1): {@code US} en dólares o
 * {@code MX} (BMV) en pesos. NVDA comprada en NASDAQ y NVDA* del SIC son series distintas.
 *
 * @param mic bolsa para el precio de hoy: XMEX en México; null en EUA, que cotiza por ticker
 */
public record PriceListing(String market, String symbol, String currency, String mic) {

  public static final String US = "US";
  public static final String MX = "MX";
  private static final Set<AssetType> PRICED = Set.of(AssetType.STOCK, AssetType.ETF);

  /**
   * Solo si todas sus compras y ventas son del mismo mercado; si el símbolo se compró en las dos
   * bolsas, la gráfica sigue como antes, sin almacén.
   */
  public static Optional<PriceListing> of(
      String symbol, AssetType assetType, List<PortfolioTransactionSnapshot> snapshots) {
    if (symbol == null || symbol.isBlank() || !PRICED.contains(assetType)) {
      return Optional.empty();
    }
    List<String> markets =
        snapshots.stream()
            .filter(s -> !"DIVIDEND".equalsIgnoreCase(s.transactionType()))
            .map(PriceListing::marketOf)
            .distinct()
            .toList();
    if (markets.size() != 1 || markets.getFirst() == null) {
      return Optional.empty();
    }
    String ticker = symbol.trim().toUpperCase(Locale.ROOT);
    return Optional.of(
        MX.equals(markets.getFirst())
            ? new PriceListing(MX, ticker, "MXN", "XMEX")
            : new PriceListing(US, ticker, "USD", null));
  }

  /** El ticker sin el asterisco del SIC, que es el que conocen los splits. */
  public String baseTicker() {
    return symbol.endsWith("*") ? symbol.substring(0, symbol.length() - 1) : symbol;
  }

  private static String marketOf(PortfolioTransactionSnapshot snapshot) {
    String mic = snapshot.mic() == null ? "" : snapshot.mic().trim().toUpperCase(Locale.ROOT);
    if ("XMEX".equals(mic)) {
      return MX;
    }
    if ("XLON".equals(mic)) {
      return null;
    }
    String currency = snapshot.currency() == null ? "" : snapshot.currency().trim();
    return currency.isEmpty() || "USD".equalsIgnoreCase(currency) ? US : null;
  }
}
