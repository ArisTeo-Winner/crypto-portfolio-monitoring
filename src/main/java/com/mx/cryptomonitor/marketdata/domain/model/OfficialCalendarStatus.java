package com.mx.cryptomonitor.marketdata.domain.model;

/** Ciclo de vida de una publicación del calendario oficial (ADR-0043 D1). */
public enum OfficialCalendarStatus {
  DRAFT,
  PUBLISHED,
  SUPERSEDED,
  WITHDRAWN,
  DISCARDED
}
