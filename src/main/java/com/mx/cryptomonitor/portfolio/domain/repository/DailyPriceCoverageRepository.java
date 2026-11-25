package com.mx.cryptomonitor.portfolio.domain.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageId;

@Repository
public interface DailyPriceCoverageRepository
    extends JpaRepository<DailyPriceCoverageEntity, DailyPriceCoverageId> {}
