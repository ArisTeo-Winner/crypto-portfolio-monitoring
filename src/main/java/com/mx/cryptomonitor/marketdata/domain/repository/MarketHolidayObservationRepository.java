package com.mx.cryptomonitor.marketdata.domain.repository;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayObservationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayObservationId;

public interface MarketHolidayObservationRepository
    extends JpaRepository<MarketHolidayObservationEntity, MarketHolidayObservationId> {

  List<MarketHolidayObservationEntity> findByMarketAndHolidayDateBetween(
      String market, LocalDate from, LocalDate to);

  boolean existsByMarketAndSourceAndHolidayDateLessThanEqual(
      String market, HolidaySource source, LocalDate date);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "DELETE FROM MarketHolidayObservationEntity o WHERE o.market = :market"
          + " AND o.source = :source AND o.holidayDate BETWEEN :from AND :to")
  int deleteCovered(
      @Param("market") String market,
      @Param("source") HolidaySource source,
      @Param("from") LocalDate from,
      @Param("to") LocalDate to);
}
