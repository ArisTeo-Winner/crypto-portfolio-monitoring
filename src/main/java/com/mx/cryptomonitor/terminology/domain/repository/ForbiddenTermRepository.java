package com.mx.cryptomonitor.terminology.domain.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.terminology.domain.model.ForbiddenTermEntity;

public interface ForbiddenTermRepository extends JpaRepository<ForbiddenTermEntity, UUID> {}
