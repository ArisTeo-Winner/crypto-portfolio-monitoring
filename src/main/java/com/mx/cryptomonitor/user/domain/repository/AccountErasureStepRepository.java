package com.mx.cryptomonitor.user.domain.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.user.domain.model.AccountErasureStep;

public interface AccountErasureStepRepository
    extends JpaRepository<AccountErasureStep, AccountErasureStep.Key> {

  List<AccountErasureStep> findByRequestId(UUID requestId);
}
