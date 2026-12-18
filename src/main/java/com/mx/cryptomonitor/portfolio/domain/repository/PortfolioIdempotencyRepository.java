package com.mx.cryptomonitor.portfolio.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIdempotencyRecord;

public interface PortfolioIdempotencyRepository
    extends JpaRepository<PortfolioIdempotencyRecord, UUID> {

  Optional<PortfolioIdempotencyRecord> findByUserIdAndOperationScopeAndIdempotencyKey(
      UUID userId, String operationScope, String idempotencyKey);

  /** ADR-0058 D4: borrado de cuenta. */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from PortfolioIdempotencyRecord r where r.userId = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
