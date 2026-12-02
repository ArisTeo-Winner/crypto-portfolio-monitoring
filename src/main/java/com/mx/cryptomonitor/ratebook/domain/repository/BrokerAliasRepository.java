package com.mx.cryptomonitor.ratebook.domain.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.ratebook.domain.model.BrokerAliasEntity;

public interface BrokerAliasRepository extends JpaRepository<BrokerAliasEntity, String> {}
