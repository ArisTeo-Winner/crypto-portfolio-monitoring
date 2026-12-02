package com.mx.cryptomonitor.ratebook.application.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;

/** Estado de un ámbito del tarifario: vigente, borradores e historial (ADR-0047 D3). */
public record RatebookOverviewResponse(
    RatebookKind kind, String scope, Entry current, List<Entry> drafts, List<Entry> history) {

  public record Entry(
      UUID id,
      int version,
      String status,
      String sourceReference,
      Instant createdAt,
      Instant publishedAt,
      long rowVersion) {}
}
