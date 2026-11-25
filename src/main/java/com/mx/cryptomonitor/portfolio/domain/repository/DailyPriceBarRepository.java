package com.mx.cryptomonitor.portfolio.domain.repository;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceBarEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceBarId;

@Repository
public interface DailyPriceBarRepository
    extends JpaRepository<DailyPriceBarEntity, DailyPriceBarId> {

  List<DailyPriceBarEntity> findByMarketAndSymbolAndBarDateBetweenOrderByBarDateAsc(
      String market, String symbol, LocalDate from, LocalDate to);
}
