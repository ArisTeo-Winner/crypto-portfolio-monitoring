package com.mx.cryptomonitor.marketdata.application.port.in;

import java.util.UUID;

import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarCommandResult;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarYearStatusResponse;
import com.mx.cryptomonitor.marketdata.application.dto.response.OfficialCalendarPublicationResponse;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarDraft;

/**
 * Publicación administrada del calendario oficial (ADR-0043 D1/D3). Cada modificación exige la
 * versión que el administrador leyó ({@code expectedVersion}, del {@code If-Match}).
 */
public interface OfficialCalendarUseCase {

  CalendarYearStatusResponse yearStatus(Market market, int year);

  CalendarCommandResult<OfficialCalendarPublicationResponse> createDraft(
      Market market, int year, OfficialCalendarDraft draft, UUID actor, String idempotencyKey);

  OfficialCalendarPublicationResponse get(Market market, UUID publicationId);

  OfficialCalendarPublicationResponse reviseDraft(
      Market market,
      UUID publicationId,
      long expectedVersion,
      OfficialCalendarDraft draft,
      UUID actor);

  OfficialCalendarPublicationResponse publish(
      Market market, UUID publicationId, long expectedVersion, UUID actor);

  OfficialCalendarPublicationResponse withdraw(
      Market market, UUID publicationId, long expectedVersion, String reason, UUID actor);

  void discardDraft(Market market, UUID publicationId, long expectedVersion, UUID actor);
}
