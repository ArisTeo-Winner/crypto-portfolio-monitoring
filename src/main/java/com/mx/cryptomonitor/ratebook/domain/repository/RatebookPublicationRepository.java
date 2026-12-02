package com.mx.cryptomonitor.ratebook.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Status;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookPublicationEntity;

public interface RatebookPublicationRepository
    extends JpaRepository<RatebookPublicationEntity, UUID> {

  Optional<RatebookPublicationEntity> findByIdAndKindAndScopeKey(
      UUID id, RatebookKind kind, String scopeKey);

  Optional<RatebookPublicationEntity> findByKindAndScopeKeyAndStatus(
      RatebookKind kind, String scopeKey, Status status);

  Optional<RatebookPublicationEntity> findTopByKindAndScopeKeyOrderByVersionDesc(
      RatebookKind kind, String scopeKey);

  Optional<RatebookPublicationEntity> findByCreatedByAndIdempotencyKey(
      UUID createdBy, String idempotencyKey);

  List<RatebookPublicationEntity> findByKindAndScopeKeyOrderByVersionDesc(
      RatebookKind kind, String scopeKey);
}
