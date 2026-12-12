package com.mx.cryptomonitor.portfolio.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIdempotencyRecord;

public interface PortfolioIdempotencyRepository
    extends JpaRepository<PortfolioIdempotencyRecord, UUID> {

  Optional<PortfolioIdempotencyRecord> findByUserIdAndOperationScopeAndIdempotencyKey(
      UUID userId, String operationScope, String idempotencyKey);
}
