package com.mx.cryptomonitor.marketdata.application.mapper;

import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarOverrideResponse;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarPreviewResponse;
import com.mx.cryptomonitor.marketdata.application.dto.response.OfficialCalendarPublicationResponse;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarOverrideEntity;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarPublicationEntity;

/**
 * Entidades del calendario a respuestas REST (ADR-0043). A mano y no con MapStruct: la respuesta
 * combina la entidad con la vista previa calculada aparte.
 */
public final class CalendarAdminMapper {

  private CalendarAdminMapper() {}

  public static OfficialCalendarPublicationResponse toResponse(
      MarketCalendarPublicationEntity p, CalendarPreviewResponse preview) {
    return new OfficialCalendarPublicationResponse(
        p.getId(),
        p.marketValue(),
        p.year(),
        p.getVersion(),
        p.getStatus(),
        p.getSourceUrl(),
        p.getSourceCapturedAt(),
        p.getEvidenceSha256(),
        p.getNotes(),
        p.sortedDays().stream()
            .map(
                d ->
                    new OfficialCalendarPublicationResponse.Day(
                        d.getHolidayDate(), d.getName(), d.getEarlyClose()))
            .toList(),
        p.getCreatedBy(),
        p.getCreatedAt(),
        p.getPublishedBy(),
        p.getPublishedAt(),
        p.getCloseReason(),
        p.getRowVersion(),
        preview);
  }

  public static CalendarOverrideResponse toResponse(MarketCalendarOverrideEntity o) {
    return new CalendarOverrideResponse(
        o.getId(),
        o.marketValue(),
        o.getOverrideDate(),
        o.getVerdict(),
        o.getEarlyClose(),
        o.getReason(),
        o.getEvidenceUrl(),
        o.getStatus(),
        o.getCreatedBy(),
        o.getCreatedAt(),
        o.getRevokedBy(),
        o.getRevokedAt(),
        o.getRevokeReason(),
        o.getRowVersion());
  }
}
