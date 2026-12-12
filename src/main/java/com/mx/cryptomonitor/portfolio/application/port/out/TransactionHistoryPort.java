package com.mx.cryptomonitor.portfolio.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TransactionHistoryPort {

  List<PortfolioTransactionSnapshot> getTransactionsByUser(UUID userId);

  default List<PortfolioTransactionSnapshot> getTransactionsByUserAndPortfolios(
      UUID userId, Collection<UUID> portfolioIds) {
    if (portfolioIds == null || portfolioIds.isEmpty()) {
      return List.of();
    }
    return getTransactionsByUser(userId).stream()
        .filter(s -> s.portfolioId() == null || portfolioIds.contains(s.portfolioId()))
        .toList();
  }
}
