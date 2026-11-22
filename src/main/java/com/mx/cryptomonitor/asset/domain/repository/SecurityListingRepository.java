package com.mx.cryptomonitor.asset.domain.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.asset.domain.model.FigiStatus;
import com.mx.cryptomonitor.asset.domain.model.SecurityListingEntity;

public interface SecurityListingRepository extends JpaRepository<SecurityListingEntity, UUID> {

  Optional<SecurityListingEntity> findByTickerAndCompositeCode(String ticker, String compositeCode);

  List<SecurityListingEntity> findByCompositeCodeAndTickerInAndLocalTickerIsNotNull(
      String compositeCode, Collection<String> tickers);

  Optional<SecurityListingEntity> findFirstByCompositeCodeAndLocalTicker(
      String compositeCode, String localTicker);

  @Query(
      "SELECT l FROM SecurityListingEntity l WHERE l.figiStatus IN :statuses"
          + " AND (l.nextAttemptAt IS NULL OR l.nextAttemptAt <= :now)"
          + " ORDER BY l.createdAt")
  List<SecurityListingEntity> findDue(
      @Param("statuses") Collection<FigiStatus> statuses, @Param("now") OffsetDateTime now);
}
