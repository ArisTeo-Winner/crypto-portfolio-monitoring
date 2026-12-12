package com.mx.cryptomonitor.portfolio.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AssetTransactionHistoryPort {

  List<PortfolioTransactionSnapshot> getTransactionsByUserAndSymbol(UUID userId, String symbol);

  default List<PortfolioTransactionSnapshot> getTransactionsByUserAndSymbolAndPortfolios(
      UUID userId, String symbol, Collection<UUID> portfolioIds) {
    if (portfolioIds == null || portfolioIds.isEmpty()) {
      return List.of();
    }
    return getTransactionsByUserAndSymbol(userId, symbol).stream()
        .filter(s -> s.portfolioId() == null || portfolioIds.contains(s.portfolioId()))
        .toList();
  }
}
