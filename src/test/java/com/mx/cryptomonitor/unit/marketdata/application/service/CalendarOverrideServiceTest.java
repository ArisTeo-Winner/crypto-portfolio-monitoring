package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort;
import com.mx.cryptomonitor.marketdata.application.service.CalendarOverrideService;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarMetrics;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.CalendarChange;
import com.mx.cryptomonitor.marketdata.application.service.MarketCalendarWriter.SourceReport;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationStateException;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.HolidayVerdict;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketCalendarOverrideEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarOverrideRepository;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class CalendarOverrideServiceTest {

  private static final Clock NOW =
      Clock.fixed(Instant.parse("2027-03-02T18:00:00Z"), ZoneOffset.UTC);
  private static final UUID ADMIN = UUID.randomUUID();
  private static final LocalDate DAY = LocalDate.of(2027, 3, 3);
  private static final String EVIDENCE = "https://www.bmv.com.mx/es/comunicados/123";

  private final MarketCalendarOverrideRepository overrides =
      mock(MarketCalendarOverrideRepository.class);
  private final MarketCalendarWriter writer = mock(MarketCalendarWriter.class);
  private final CalendarAuditPort audit = mock(CalendarAuditPort.class);
  private final CalendarOverrideService service =
      new CalendarOverrideService(
          overrides, writer, audit, new MarketCalendarMetrics(new SimpleMeterRegistry()), NOW);

  @Test
  void anExtraordinaryClosureBecomesAManualObservationForThatDayOnly() {
    when(overrides.saveAndFlush(any())).thenAnswer(inv -> versioned(inv.getArgument(0)));
    when(writer.apply(any(), any(), any(), anyList()))
        .thenReturn(new CalendarChange(1, 0, 0, Map.of()));

    var result =
        service.create(
            Market.MX_BMV,
            DAY,
            HolidayVerdict.CLOSED,
            null,
            "Cierre extraordinario anunciado por la BMV",
            EVIDENCE,
            ADMIN,
            "override-0001");

    assertThat(result.replayed()).isFalse();
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<SourceReport>> reports = ArgumentCaptor.forClass(List.class);
    verify(writer).apply(eq(Market.MX_BMV), eq(DAY), eq(DAY), reports.capture());
    SourceReport manual = reports.getValue().get(0);
    assertThat(manual.source()).isEqualTo(HolidaySource.MANUAL);
    assertThat(manual.observations())
        .singleElement()
        .satisfies(
            o -> {
              assertThat(o.date()).isEqualTo(DAY);
              assertThat(o.verdict()).isEqualTo(HolidayVerdict.CLOSED);
            });
    verify(audit).record(eq(CalendarAuditPort.Action.OVERRIDE_CREATED), eq(ADMIN), any());
  }

  @Test
  void onlyOneActiveOverridePerDay() {
    when(overrides.existsByMarketAndOverrideDateAndStatus("MX_BMV", DAY, "ACTIVE"))
        .thenReturn(true);

    assertThatThrownBy(
            () ->
                service.create(
                    Market.MX_BMV,
                    DAY,
                    HolidayVerdict.OPEN,
                    null,
                    "Corrección",
                    EVIDENCE,
                    ADMIN,
                    "override-0002"))
        .isInstanceOf(CalendarPublicationStateException.class);
  }

  @Test
  void revokingClearsTheManualObservationSoTheEvidenceDecidesAgain() {
    MarketCalendarOverrideEntity active =
        versioned(
            MarketCalendarOverrideEntity.create(
                Market.MX_BMV,
                DAY,
                HolidayVerdict.CLOSED,
                null,
                "x",
                EVIDENCE,
                ADMIN,
                NOW.instant(),
                null));
    when(overrides.findByIdAndMarket(active.getId(), "MX_BMV"))
        .thenReturn(java.util.Optional.of(active));
    when(writer.apply(any(), any(), any(), anyList()))
        .thenReturn(new CalendarChange(0, 0, 1, Map.of()));

    service.revoke(Market.MX_BMV, active.getId(), 0L, "La BMV canceló el cierre", ADMIN);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<SourceReport>> reports = ArgumentCaptor.forClass(List.class);
    verify(writer).apply(eq(Market.MX_BMV), eq(DAY), eq(DAY), reports.capture());
    assertThat(reports.getValue().get(0).observations()).isEmpty();
    assertThat(active.getStatus()).isEqualTo("REVOKED");
  }

  private static MarketCalendarOverrideEntity versioned(MarketCalendarOverrideEntity entity) {
    org.springframework.test.util.ReflectionTestUtils.setField(entity, "rowVersion", 0L);
    return entity;
  }
}
