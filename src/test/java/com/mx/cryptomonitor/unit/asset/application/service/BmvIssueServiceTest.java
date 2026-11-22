package com.mx.cryptomonitor.unit.asset.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.IdType;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.InstrumentIdentity;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingOutcome;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingQuery;
import com.mx.cryptomonitor.asset.application.service.BmvIssueService;

/**
 * Referencia de EUA de una clave de la BMV (ADR-0032 D6). Respuestas de OpenFIGI tomadas en vivo el
 * 2026-11-21.
 */
@ExtendWith(MockitoExtension.class)
class BmvIssueServiceTest {

  @Mock private InstrumentIdentityPort openFigi;

  private BmvIssueService service;

  @BeforeEach
  void setUp() {
    service = new BmvIssueService(openFigi, true);
  }

  @Test
  void melinIsTheSicListingOfMercadoLibre() {
    openFigiKnows("MELIN", "BBG001SM32G3", "MELI");

    assertThat(service.referenceTicker("MELIN")).contains("MELI");
  }

  @Test
  void aSingleSeriesSicListingIsFoundWithItsAsterisk() {
    when(openFigi.map(List.of(new MappingQuery(IdType.TICKER, "NVDA", "MM"))))
        .thenReturn(List.of(MappingOutcome.notFound()));
    openFigiKnows("NVDA*", "BBG001S5TZJ6", "NVDA");

    assertThat(service.referenceTicker("NVDA")).contains("NVDA");
  }

  @ParameterizedTest(name = "{0}: su listado en EUA es {2}, otro ticker: sin referencia")
  @CsvSource({
    "FMTY14, BBG0078SRQQ9, FMTYF",
    "BIMBOA, BBG001SF7C72, GRBMF",
    "AMXB,   BBG001SF8L44, AMXOF",
  })
  void mexicanIssuersHaveNoReference(String boardKey, String shareClass, String usTicker) {
    openFigiKnows(boardKey, shareClass, usTicker);

    assertThat(service.referenceTicker(boardKey)).isEmpty();
  }

  @Test
  void unknownToOpenFigiHasNoReference() {
    when(openFigi.map(List.of(new MappingQuery(IdType.TICKER, "XYZA", "MM"))))
        .thenReturn(List.of(MappingOutcome.notFound()));
    when(openFigi.map(List.of(new MappingQuery(IdType.TICKER, "XYZA*", "MM"))))
        .thenReturn(List.of(MappingOutcome.notFound()));

    assertThat(service.referenceTicker("XYZA")).isEmpty();
  }

  @Test
  void theAnswerIsRememberedButAFailureIsNot() {
    when(openFigi.map(List.of(new MappingQuery(IdType.TICKER, "MELIN", "MM"))))
        .thenReturn(List.of(MappingOutcome.error()))
        .thenReturn(List.of(found("BBG001SM32G3", "MELIN", "MM")));
    when(openFigi.map(List.of(new MappingQuery(IdType.SHARE_CLASS_FIGI, "BBG001SM32G3", "US"))))
        .thenReturn(List.of(found("BBG001SM32G3", "MELI", "US")));

    assertThat(service.referenceTicker("MELIN")).isEmpty();
    assertThat(service.referenceTicker("melin")).contains("MELI");
    assertThat(service.referenceTicker("MELIN")).contains("MELI");

    verify(openFigi, times(3)).map(anyList());
  }

  @Test
  void withTheProviderOffThereIsNoReference() {
    BmvIssueService offline = new BmvIssueService(openFigi, false);

    assertThat(offline.referenceTicker("MELIN")).isEmpty();
    verify(openFigi, never()).map(anyList());
  }

  @Test
  void blankTickerNeverAsksAnyone() {
    assertThat(service.referenceTicker(" ")).isEmpty();
    assertThat(service.referenceTicker(null)).isEmpty();
    verifyNoInteractions(openFigi);
  }

  private void openFigiKnows(String boardKey, String shareClass, String usTicker) {
    when(openFigi.map(List.of(new MappingQuery(IdType.TICKER, boardKey, "MM"))))
        .thenReturn(List.of(found(shareClass, boardKey, "MM")));
    when(openFigi.map(List.of(new MappingQuery(IdType.SHARE_CLASS_FIGI, shareClass, "US"))))
        .thenReturn(List.of(found(shareClass, usTicker, "US")));
  }

  private static MappingOutcome found(String shareClass, String ticker, String exch) {
    return MappingOutcome.found(
        new InstrumentIdentity("BBG", shareClass, "Common Stock", "Equity", "NAME", ticker, exch));
  }
}
