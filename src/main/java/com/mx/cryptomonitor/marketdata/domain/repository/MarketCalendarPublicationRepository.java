package com.mx.cryptomonitor.marketdata.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarPublicationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarStatus;

public interface MarketCalendarPublicationRepository
    extends JpaRepository<MarketCalendarPublicationEntity, UUID> {

  Optional<MarketCalendarPublicationEntity> findByIdAndMarket(UUID id, String market);

  Optional<MarketCalendarPublicationEntity> findByMarketAndCalendarYearAndStatus(
      String market, short calendarYear, OfficialCalendarStatus status);

  Optional<MarketCalendarPublicationEntity> findTopByMarketAndCalendarYearOrderByVersionDesc(
      String market, short calendarYear);

  Optional<MarketCalendarPublicationEntity> findByCreatedByAndIdempotencyKey(
      UUID createdBy, String idempotencyKey);

  List<MarketCalendarPublicationEntity> findByMarketAndCalendarYearOrderByVersionDesc(
      String market, short calendarYear);

  boolean existsByMarketAndCalendarYearAndStatus(
      String market, short calendarYear, OfficialCalendarStatus status);
}
