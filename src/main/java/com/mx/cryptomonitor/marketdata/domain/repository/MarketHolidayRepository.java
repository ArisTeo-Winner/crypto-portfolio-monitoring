package com.mx.cryptomonitor.marketdata.domain.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;

public interface MarketHolidayRepository
    extends JpaRepository<MarketHolidayEntity, java.util.UUID> {

  List<MarketHolidayEntity> findByMarket(String market);

  List<MarketHolidayEntity> findByMarketAndHolidayDateBetween(
      String market, LocalDate from, LocalDate to);

  long countByMarketAndStatus(String market, String status);

  Optional<MarketHolidayEntity> findTopByMarketOrderByHolidayDateDesc(String market);
}
