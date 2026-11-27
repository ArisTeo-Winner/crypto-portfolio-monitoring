package com.mx.cryptomonitor.marketdata.domain.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarOverrideEntity;

public interface MarketCalendarOverrideRepository
    extends JpaRepository<MarketCalendarOverrideEntity, UUID> {

  Optional<MarketCalendarOverrideEntity> findByIdAndMarket(UUID id, String market);

  Optional<MarketCalendarOverrideEntity> findByCreatedByAndIdempotencyKey(
      UUID createdBy, String idempotencyKey);

  boolean existsByMarketAndOverrideDateAndStatus(String market, LocalDate date, String status);

  List<MarketCalendarOverrideEntity> findByMarketAndStatusAndOverrideDateBetween(
      String market, String status, LocalDate from, LocalDate to);

  long countByStatus(String status);
}
