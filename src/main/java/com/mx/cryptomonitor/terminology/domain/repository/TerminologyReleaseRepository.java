package com.mx.cryptomonitor.terminology.domain.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.terminology.domain.model.TerminologyReleaseEntity;

public interface TerminologyReleaseRepository
    extends JpaRepository<TerminologyReleaseEntity, String> {}
