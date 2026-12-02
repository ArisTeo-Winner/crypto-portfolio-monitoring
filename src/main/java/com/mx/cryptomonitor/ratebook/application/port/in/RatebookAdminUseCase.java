package com.mx.cryptomonitor.ratebook.application.port.in;

import java.util.UUID;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookCommandResult;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookOverviewResponse;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookPublicationResponse;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookDraft;

/** Administración del tarifario: borrador → vista previa → publicar (ADR-0047 D3). */
public interface RatebookAdminUseCase {

  RatebookOverviewResponse overview(RatebookKind kind, String scope);

  RatebookCommandResult<RatebookPublicationResponse> createDraft(
      RatebookKind kind, String scope, RatebookDraft draft, UUID actor, String idempotencyKey);

  RatebookPublicationResponse get(RatebookKind kind, String scope, UUID publicationId);

  RatebookPublicationResponse reviseDraft(
      RatebookKind kind,
      String scope,
      UUID publicationId,
      long expectedVersion,
      RatebookDraft draft,
      UUID actor);

  RatebookPublicationResponse publish(
      RatebookKind kind, String scope, UUID publicationId, long expectedVersion, UUID actor);

  RatebookPublicationResponse withdraw(
      RatebookKind kind,
      String scope,
      UUID publicationId,
      long expectedVersion,
      String reason,
      UUID actor);

  void discardDraft(
      RatebookKind kind, String scope, UUID publicationId, long expectedVersion, UUID actor);
}
