package com.mx.cryptomonitor.statementimport.application.port.in;

import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.statementimport.application.dto.response.StatementImportJobResponse;
import com.mx.cryptomonitor.statementimport.domain.model.UploadedDocument;

public interface EnqueueStatementImportUseCase {

  StatementImportJobResponse enqueueGbmStatement(UUID userId, UploadedDocument document);

  default StatementImportJobResponse enqueueGbmStatement(
      UUID userId, UploadedDocument document, UUID portfolioId) {
    return enqueueGbmStatement(userId, document);
  }

  List<StatementImportJobResponse> enqueueDriveWealthConfirmations(
      UUID userId, List<UploadedDocument> documents);

  default List<StatementImportJobResponse> enqueueDriveWealthConfirmations(
      UUID userId, List<UploadedDocument> documents, UUID portfolioId) {
    return enqueueDriveWealthConfirmations(userId, documents);
  }

  /** Encola documentos cuyo broker/tipo se detecta al procesarlos (routing automatico). */
  List<StatementImportJobResponse> enqueueAutoDetected(
      UUID userId, List<UploadedDocument> documents);

  default List<StatementImportJobResponse> enqueueAutoDetected(
      UUID userId, List<UploadedDocument> documents, UUID portfolioId) {
    return enqueueAutoDetected(userId, documents);
  }
}
