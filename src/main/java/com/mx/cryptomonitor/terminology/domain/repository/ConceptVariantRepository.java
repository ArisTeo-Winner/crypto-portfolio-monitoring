package com.mx.cryptomonitor.terminology.domain.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.terminology.domain.model.ConceptVariantEntity;

public interface ConceptVariantRepository extends JpaRepository<ConceptVariantEntity, UUID> {}
