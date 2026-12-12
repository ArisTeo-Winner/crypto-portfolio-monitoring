package com.mx.cryptomonitor.statementimport.application.dto.response;

import java.time.OffsetDateTime;
import java.util.UUID;

public record StatementImportJobResponse(
    UUID jobId,
    String fileName,
    String jobType,
    String status,
    StatementImportResult result,
    String errorMessage,
    int attemptCount,
    OffsetDateTime createdAt,
    OffsetDateTime completedAt,
    UUID portfolioId) {

  /** Compat: sin portfolioId (tests previos a ADR-0052). */
  public StatementImportJobResponse(
      UUID jobId,
      String fileName,
      String jobType,
      String status,
      StatementImportResult result,
      String errorMessage,
      int attemptCount,
      OffsetDateTime createdAt,
      OffsetDateTime completedAt) {
    this(
        jobId,
        fileName,
        jobType,
        status,
        result,
        errorMessage,
        attemptCount,
        createdAt,
        completedAt,
        null);
  }
}
