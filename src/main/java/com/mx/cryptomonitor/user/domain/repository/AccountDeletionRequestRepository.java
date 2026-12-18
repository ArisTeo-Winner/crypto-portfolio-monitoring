package com.mx.cryptomonitor.user.domain.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.user.domain.model.AccountDeletionRequest;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionStatus;

public interface AccountDeletionRequestRepository
    extends JpaRepository<AccountDeletionRequest, UUID> {

  Optional<AccountDeletionRequest> findByCancelTokenHash(String cancelTokenHash);

  boolean existsByUserIdAndStatusIn(UUID userId, Collection<AccountDeletionStatus> statuses);

  /** Solicitudes cuya gracia venció, las más antiguas primero. */
  @Query(
      "select r.id from AccountDeletionRequest r where r.status = "
          + "com.mx.cryptomonitor.user.domain.model.AccountDeletionStatus.DELETION_PENDING"
          + " and r.scheduledFor <= :now order by r.scheduledFor")
  List<UUID> findDueIds(@Param("now") Instant now, Limit limit);

  /** Borrados cuyo módulo en turno no confirmó antes de {@code cutoff} y aún sin alerta. */
  @Query(
      "select r.id from AccountDeletionRequest r where r.status = "
          + "com.mx.cryptomonitor.user.domain.model.AccountDeletionStatus.ERASING"
          + " and r.alertedAt is null and (r.dispatchedAt is null or r.dispatchedAt <= :cutoff)"
          + " order by r.dispatchedAt")
  List<UUID> findStalledIds(@Param("cutoff") Instant cutoff, Limit limit);
}
