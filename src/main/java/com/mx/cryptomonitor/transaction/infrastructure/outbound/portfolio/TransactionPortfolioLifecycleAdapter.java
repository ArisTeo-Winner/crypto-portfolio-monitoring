package com.mx.cryptomonitor.transaction.infrastructure.outbound.portfolio;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionLifecyclePort;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TransactionPortfolioLifecycleAdapter implements PortfolioTransactionLifecyclePort {

  private final TransactionRepository transactionRepository;

  @Override
  public long countTransactions(UUID userId, UUID portfolioId) {
    return transactionRepository.countByUserAndPortfolio(userId, portfolioId);
  }

  @Override
  public void softDeleteTransactions(UUID userId, UUID portfolioId, OffsetDateTime at) {
    transactionRepository.softDeleteByPortfolio(userId, portfolioId, at);
  }

  @Override
  public void restoreTransactions(UUID userId, UUID portfolioId) {
    transactionRepository.restoreByPortfolio(userId, portfolioId);
  }
}
