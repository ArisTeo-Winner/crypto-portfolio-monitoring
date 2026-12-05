package com.mx.cryptomonitor.terminology.domain.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.terminology.domain.model.ConceptEntity;

public interface ConceptRepository extends JpaRepository<ConceptEntity, String> {}
