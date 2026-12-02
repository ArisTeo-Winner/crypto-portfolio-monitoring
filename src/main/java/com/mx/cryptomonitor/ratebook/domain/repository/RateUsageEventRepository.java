package com.mx.cryptomonitor.ratebook.domain.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.ratebook.domain.model.RateUsageEventEntity;

public interface RateUsageEventRepository extends JpaRepository<RateUsageEventEntity, UUID> {}
