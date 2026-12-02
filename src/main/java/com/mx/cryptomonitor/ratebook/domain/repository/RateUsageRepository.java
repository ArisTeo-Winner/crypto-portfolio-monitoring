package com.mx.cryptomonitor.ratebook.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.ratebook.domain.model.RateUsageEntity;

public interface RateUsageRepository extends JpaRepository<RateUsageEntity, RateUsageEntity.Key> {

  List<RateUsageEntity> findByIdPublicationIdAndIdRuleKeyIn(
      UUID publicationId, Collection<String> ruleKeys);
}
