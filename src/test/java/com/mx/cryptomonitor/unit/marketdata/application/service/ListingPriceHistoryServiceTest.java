package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.application.port.out.BmvMarketDataPort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingPriceHistoryPort.ListingClose;
import com.mx.cryptomonitor.marketdata.application.service.ListingPriceHistoryService;
import com.mx.cryptomonitor.marketdata.domain.model.BmvHistoricalPoint;

import reactor.core.publisher.Mono;

/** Nombres de DataBursatil verificados en vivo el 2026-11-22: BIMBOA, MELIN y NVDA* responden. */
class ListingPriceHistoryServiceTest {

  private static final LocalDate FROM = LocalDate.of(2026, 11, 16);
  private static final LocalDate TO = LocalDate.of(2026, 11, 20);

  private final BmvMarketDataPort databursatil = mock(BmvMarketDataPort.class);
  private final ListingPriceHistoryService service = new ListingPriceHistoryService(databursatil);

  @Test
  void localIssuerIsAskedByItsTicker() {
    when(databursatil.getHistory("BIMBOA", FROM, TO))
        .thenReturn(Mono.just(Map.of(TO, point(TO, "71.78"))));

    assertThat(service.dailyCloses("BIMBOA", "XMEX", FROM, TO))
        .contains(List.of(new ListingClose(TO, new BigDecimal("71.78"))));
  }

  @Test
  void sicListingFallsBackToTheAsteriskSeries() {
    when(databursatil.getHistory("NVDA", FROM, TO))
        .thenReturn(Mono.error(new IllegalStateException("Emisora y/o serie desconocida")));
    when(databursatil.getHistory("NVDA*", FROM, TO))
        .thenReturn(Mono.just(Map.of(TO, point(TO, "2437.39"))));

    assertThat(service.dailyCloses("NVDA", "XMEX", FROM, TO))
        .contains(List.of(new ListingClose(TO, new BigDecimal("2437.39"))));
  }

  @Test
  void unknownListingIsReportedAsUnknownNotAsNoSessions() {
    when(databursatil.getHistory("ZZZ", FROM, TO))
        .thenReturn(Mono.error(new IllegalStateException("desconocida")));
    when(databursatil.getHistory("ZZZ*", FROM, TO))
        .thenReturn(Mono.error(new IllegalStateException("desconocida")));

    assertThat(service.dailyCloses("ZZZ", "XMEX", FROM, TO)).isEmpty();
  }

  @Test
  void otherExchangesHaveNoHistoryOfTheirOwn() {
    assertThat(service.dailyCloses("WETO", "XNAS", FROM, TO)).isEmpty();
    verifyNoInteractions(databursatil);
  }

  private static BmvHistoricalPoint point(LocalDate date, String close) {
    return new BmvHistoricalPoint(date, new BigDecimal(close), BigDecimal.ONE);
  }
}
