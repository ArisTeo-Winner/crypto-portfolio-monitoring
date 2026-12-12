package com.mx.cryptomonitor.transaction.application.port.out;

import java.util.Optional;
import java.util.UUID;

public interface PortfolioProjectionSyncPort {

  void reconcileUserPortfolio(UUID userId);

  void recordUserPortfolioSnapshot(UUID userId);

  Optional<UUID> resolvePortfolioEntryId(UUID userId, String assetSymbol);

  /** Posición del símbolo en la moneda de la operación (ADR-0032 D2). */
  default Optional<UUID> resolvePortfolioEntryId(UUID userId, String assetSymbol, String currency) {
    return resolvePortfolioEntryId(userId, assetSymbol);
  }

  /** Posición del símbolo en un portafolio específico y moneda (ADR-0052 R6). */
  default Optional<UUID> resolvePortfolioEntryId(
      UUID userId, UUID portfolioId, String assetSymbol, String currency) {
    return resolvePortfolioEntryId(userId, assetSymbol, currency);
  }
}
