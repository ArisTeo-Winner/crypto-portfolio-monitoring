package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarCommandResult;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarOverrideResponse;
import com.mx.cryptomonitor.marketdata.application.mapper.CalendarAdminMapper;
import com.mx.cryptomonitor.marketdata.application.port.in.CalendarOverrideUseCase;
import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort;
import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort.Action;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.SourceReport;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationNotFoundException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationStateException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarVersionMismatchException;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarOverrideEntity;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarRules;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarOverrideRepository;

/**
 * Ajustes de un solo día (ADR-0043 D2): cada ajuste es una observación {@code MANUAL}, que gana
 * sobre cualquier otra fuente (ADR-0042 R1). Revocarlo borra esa observación y el día vuelve a
 * decidirse por la evidencia.
 */
@Service
public class CalendarOverrideService implements CalendarOverrideUseCase {

  private final MarketCalendarOverrideRepository overrides;
  private final MarketCalendarWriter writer;
  private final CalendarAuditPort audit;
  private final MarketCalendarMetrics metrics;
  private final Clock clock;

  public CalendarOverrideService(
      MarketCalendarOverrideRepository overrides,
      MarketCalendarWriter writer,
      CalendarAuditPort audit,
      MarketCalendarMetrics metrics,
      Clock clock) {
    this.overrides = overrides;
    this.writer = writer;
    this.audit = audit;
    this.metrics = metrics;
    this.clock = clock;
  }

  @Override
  @Transactional
  public CalendarCommandResult<CalendarOverrideResponse> create(
      Market market,
      LocalDate date,
      HolidayVerdict verdict,
      LocalTime earlyClose,
      String reason,
      String evidenceUrl,
      UUID actor,
      String idempotencyKey) {
    Optional<MarketCalendarOverrideEntity> replay =
        overrides.findByCreatedByAndIdempotencyKey(actor, idempotencyKey);
    if (replay.isPresent()) {
      return new CalendarCommandResult<>(CalendarAdminMapper.toResponse(replay.get()), true);
    }
    LocalDate today = LocalDate.now(clock.withZone(market.zone()));
    OfficialCalendarRules.validateOverride(
        market, date, verdict, earlyClose, reason, evidenceUrl, today);
    if (overrides.existsByMarketAndOverrideDateAndStatus(
        market.name(), date, MarketCalendarOverrideEntity.ACTIVE)) {
      throw new CalendarPublicationStateException(
          "Ya hay un ajuste activo para " + date + "; revócalo antes de registrar otro");
    }
    MarketCalendarOverrideEntity override =
        overrides.saveAndFlush(
            MarketCalendarOverrideEntity.create(
                market,
                date,
                verdict,
                earlyClose,
                reason,
                evidenceUrl,
                actor,
                clock.instant(),
                idempotencyKey));
    writer.apply(
        market,
        date,
        date,
        List.of(
            new SourceReport(HolidaySource.MANUAL, date, date, List.of(override.toObservation()))));
    audit.record(
        Action.OVERRIDE_CREATED,
        actor,
        "Ajuste " + market + " " + date + " → " + verdict + ": " + override.getReason());
    metrics.activeOverrides(overrides.countByStatus(MarketCalendarOverrideEntity.ACTIVE));
    return new CalendarCommandResult<>(CalendarAdminMapper.toResponse(override), false);
  }

  @Override
  @Transactional
  public CalendarOverrideResponse revoke(
      Market market, UUID overrideId, long expectedVersion, String reason, UUID actor) {
    OfficialCalendarRules.validateReason(reason);
    MarketCalendarOverrideEntity override =
        overrides
            .findByIdAndMarket(overrideId, market.name())
            .orElseThrow(
                () ->
                    new CalendarPublicationNotFoundException(
                        "No existe el ajuste " + overrideId + " en " + market));
    if (override.getRowVersion() != expectedVersion) {
      throw new CalendarVersionMismatchException(override.getRowVersion());
    }
    override.revoke(actor, clock.instant(), reason);
    overrides.saveAndFlush(override);
    LocalDate date = override.getOverrideDate();
    writer.apply(
        market, date, date, List.of(new SourceReport(HolidaySource.MANUAL, date, date, List.of())));
    audit.record(
        Action.OVERRIDE_REVOKED,
        actor,
        "Ajuste " + market + " " + date + " revocado: " + reason.trim());
    metrics.activeOverrides(overrides.countByStatus(MarketCalendarOverrideEntity.ACTIVE));
    return CalendarAdminMapper.toResponse(override);
  }
}
