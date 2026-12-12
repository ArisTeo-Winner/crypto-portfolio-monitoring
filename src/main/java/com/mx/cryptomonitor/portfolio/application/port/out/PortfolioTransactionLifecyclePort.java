package com.mx.cryptomonitor.portfolio.application.port.out;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Operaciones de transaction sobre las operaciones de un portafolio (ADR-0052 R8). */
public interface PortfolioTransactionLifecyclePort {

  long countTransactions(UUID userId, UUID portfolioId);

  void softDeleteTransactions(UUID userId, UUID portfolioId, OffsetDateTime at);

  void restoreTransactions(UUID userId, UUID portfolioId);
}
