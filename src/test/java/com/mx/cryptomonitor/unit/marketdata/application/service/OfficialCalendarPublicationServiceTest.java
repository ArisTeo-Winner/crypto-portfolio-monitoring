package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarPreviewResponse;
import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarMetrics;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.CalendarChange;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.SourceReport;
import com.mx.cryptomonitor.marketdata.application.service.OfficialCalendarPreview;
import com.mx.cryptomonitor.marketdata.application.service.OfficialCalendarPublicationService;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarApprovalRequiredException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarVersionMismatchException;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayObservation;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarPublicationEntity;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarDraft;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarStatus;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarOverrideRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarPublicationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class OfficialCalendarPublicationServiceTest {

  private static final Clock NOW =
      Clock.fixed(Instant.parse("2026-12-03T18:00:00Z"), ZoneOffset.UTC);
  private static final UUID AUTHOR = UUID.randomUUID();
  private static final UUID APPROVER = UUID.randomUUID();
  private static final CalendarPreviewResponse NO_PREVIEW =
      new CalendarPreviewResponse(
          new CalendarPreviewResponse.Summary(0, 0, List.of()),
          new CalendarPreviewResponse.Diff(List.of(), List.of(), List.of()),
          List.of(),
          List.of());

  private final MarketCalendarPublicationRepository publications =
      mock(MarketCalendarPublicationRepository.class);
  private final MarketCalendarWriter writer = mock(MarketCalendarWriter.class);
  private final OfficialCalendarPreview preview = mock(OfficialCalendarPreview.class);
  private final CalendarAuditPort audit = mock(CalendarAuditPort.class);

  @BeforeEach
  void setUp() {
    when(preview.of(any())).thenReturn(NO_PREVIEW);
    when(publications.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    when(writer.apply(any(), any(), any(), anyList()))
        .thenReturn(new CalendarChange(1, 0, 0, Map.of()));
  }

  @Test
  void publishingTurnsTheCompleteListIntoClosuresAndSessionsForEveryWeekdayOfTheYear() {
    MarketCalendarPublicationEntity draft = draft(AUTHOR, "2027-01-01", "2027-11-02");
    givenLoaded(draft);

    service(false).publish(Market.MX_BMV, draft.getId(), 0L, AUTHOR);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<SourceReport>> reports = ArgumentCaptor.forClass(List.class);
    verify(writer)
        .apply(
            eq(Market.MX_BMV),
            eq(LocalDate.of(2027, 1, 1)),
            eq(LocalDate.of(2027, 12, 31)),
            reports.capture());
    SourceReport official = reports.getValue().get(0);
    assertThat(official.source()).isEqualTo(HolidaySource.BMV_OFFICIAL);
    assertThat(official.observations()).hasSize(261); // días hábiles de 2027
    assertThat(official.observations())
        .filteredOn(o -> o.verdict() == HolidayVerdict.CLOSED)
        .extracting(HolidayObservation::date)
        .containsExactly(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 11, 2));
    assertThat(draft.getStatus()).isEqualTo(OfficialCalendarStatus.PUBLISHED);
    verify(audit).record(eq(CalendarAuditPort.Action.PUBLISHED), eq(AUTHOR), any());
  }

  @Test
  void publishingAReplacementSupersedesTheCurrentVersionFirst() {
    MarketCalendarPublicationEntity current = draft(AUTHOR, "2027-01-01");
    current.publish(AUTHOR, NOW.instant(), null);
    MarketCalendarPublicationEntity replacement = draft(AUTHOR, "2027-01-01", "2027-11-02");
    givenLoaded(replacement);
    when(publications.findByMarketAndCalendarYearAndStatus(
            "MX_BMV", (short) 2027, OfficialCalendarStatus.PUBLISHED))
        .thenReturn(Optional.of(current));

    service(false).publish(Market.MX_BMV, replacement.getId(), 0L, AUTHOR);

    assertThat(current.getStatus()).isEqualTo(OfficialCalendarStatus.SUPERSEDED);
    assertThat(replacement.getSupersedesId()).isEqualTo(current.getId());
  }

  @Test
  void withFourEyesTheAuthorCannotPublishButAnotherAdminCan() {
    MarketCalendarPublicationEntity draft = draft(AUTHOR, "2027-01-01");
    givenLoaded(draft);

    assertThatThrownBy(() -> service(true).publish(Market.MX_BMV, draft.getId(), 0L, AUTHOR))
        .isInstanceOf(CalendarApprovalRequiredException.class);
    verify(writer, never()).apply(any(), any(), any(), anyList());

    service(true).publish(Market.MX_BMV, draft.getId(), 0L, APPROVER);
    assertThat(draft.getPublishedBy()).isEqualTo(APPROVER);
  }

  @Test
  void aStaleIfMatchIsRejectedBeforeTouchingAnything() {
    MarketCalendarPublicationEntity draft = draft(AUTHOR, "2027-01-01");
    givenLoaded(draft);

    assertThatThrownBy(() -> service(false).publish(Market.MX_BMV, draft.getId(), 7L, AUTHOR))
        .isInstanceOf(CalendarVersionMismatchException.class);
    assertThat(draft.getStatus()).isEqualTo(OfficialCalendarStatus.DRAFT);
  }

  @Test
  void theSameIdempotencyKeyReturnsTheExistingDraftWithoutCreatingAnother() {
    MarketCalendarPublicationEntity existing = draft(AUTHOR, "2027-01-01");
    when(publications.findByCreatedByAndIdempotencyKey(AUTHOR, "key-12345678"))
        .thenReturn(Optional.of(existing));

    var result =
        service(false)
            .createDraft(Market.MX_BMV, 2027, captured("2027-01-01"), AUTHOR, "key-12345678");

    assertThat(result.replayed()).isTrue();
    assertThat(result.body().id()).isEqualTo(existing.getId());
    verify(publications, never()).saveAndFlush(any());
  }

  @Test
  void withdrawingRemovesTheOfficialEvidenceSoTheYearFallsBackToTheWitnesses() {
    MarketCalendarPublicationEntity published = draft(AUTHOR, "2027-01-01");
    published.publish(AUTHOR, NOW.instant(), null);
    givenLoaded(published);

    service(false).withdraw(Market.MX_BMV, published.getId(), 0L, "Captura equivocada", AUTHOR);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<SourceReport>> reports = ArgumentCaptor.forClass(List.class);
    verify(writer).apply(eq(Market.MX_BMV), any(), any(), reports.capture());
    assertThat(reports.getValue().get(0).observations()).isEmpty();
    assertThat(published.getStatus()).isEqualTo(OfficialCalendarStatus.WITHDRAWN);
  }

  private void givenLoaded(MarketCalendarPublicationEntity publication) {
    when(publications.findByIdAndMarket(publication.getId(), "MX_BMV"))
        .thenReturn(Optional.of(publication));
  }

  private OfficialCalendarPublicationService service(boolean fourEyes) {
    return new OfficialCalendarPublicationService(
        publications,
        mock(MarketCalendarOverrideRepository.class),
        mock(MarketHolidayRepository.class),
        mock(MarketHolidayObservationRepository.class),
        writer,
        preview,
        audit,
        new MarketCalendarMetrics(new SimpleMeterRegistry()),
        NOW,
        fourEyes);
  }

  // Una entidad recién creada no tiene versión hasta que Hibernate la persiste; aquí se fija en 0.
  private static MarketCalendarPublicationEntity draft(UUID author, String... dates) {
    MarketCalendarPublicationEntity p =
        MarketCalendarPublicationEntity.draft(
            Market.MX_BMV, 2027, 1, captured(dates), author, NOW.instant(), null);
    org.springframework.test.util.ReflectionTestUtils.setField(p, "rowVersion", 0L);
    return p;
  }

  private static OfficialCalendarDraft captured(String... dates) {
    return new OfficialCalendarDraft(
        "https://www.bmv.com.mx/x",
        LocalDate.of(2026, 12, 3),
        null,
        null,
        java.util.Arrays.stream(dates)
            .map(d -> new OfficialCalendarDraft.Day(LocalDate.parse(d), "Festivo", null))
            .toList());
  }
}
