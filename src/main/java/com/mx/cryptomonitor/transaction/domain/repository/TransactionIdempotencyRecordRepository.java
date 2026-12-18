package com.mx.cryptomonitor.transaction.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.transaction.domain.model.TransactionIdempotencyRecord;

public interface TransactionIdempotencyRecordRepository
    extends JpaRepository<TransactionIdempotencyRecord, UUID> {

  Optional<TransactionIdempotencyRecord> findByUserIdAndOperationScopeAndIdempotencyKey(
      UUID userId, String operationScope, String idempotencyKey);

  void deleteByResultTransactionId(UUID resultTransactionId);

  /** ADR-0058 D4: borrado de cuenta. */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from TransactionIdempotencyRecord r where r.userId = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
