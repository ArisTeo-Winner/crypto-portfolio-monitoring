package com.mx.cryptomonitor.unit.asset.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.IdType;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.InstrumentIdentity;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingOutcome;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingQuery;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceOutcome;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceStatus;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.ListingKey;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.Outcome;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.Resolution;

/** Resolución de listados (ADR-0040 F2). FIGIs reales de OpenFIGI y Massive, 2026-11-20. */
@ExtendWith(MockitoExtension.class)
class ListingIdentityResolverTest {

  private static final String MELI_US = "BBG000GQPB11";
  private static final String MELI_MM = "BBG000K2KZP5";
  private static final String MELI_SHARE_CLASS = "BBG001SM32G3";

  @Mock private InstrumentIdentityPort openFigi;
  @Mock private UsListingReferencePort massive;

  private ListingIdentityResolver resolver;

  @BeforeEach
  void setUp() {
    resolver = new ListingIdentityResolver(openFigi, massive);
  }

  @Test
  void usListingTakesFigiFromOpenFigiAndPrimaryExchangeFromMassive() {
    when(openFigi.map(List.of(ticker("MELI", "US"))))
        .thenReturn(List.of(found(MELI_US, MELI_SHARE_CLASS, "MELI", "US")));
    when(massive.lookup("MELI"))
        .thenReturn(
            new ReferenceOutcome(
                ReferenceStatus.FOUND, MELI_US, MELI_SHARE_CLASS, "XNAS", "Mercado Libre"));

    Resolution resolution = resolver.resolve(new ListingKey("MELI", "US", null, "USD"));

    assertThat(resolution.outcome()).isEqualTo(Outcome.RESOLVED);
    assertThat(resolution.compositeFigi()).isEqualTo(MELI_US);
    assertThat(resolution.mic()).isEqualTo("XNAS");
    assertThat(resolution.quoteCurrency()).isEqualTo("USD");
    assertThat(resolution.source()).isEqualTo("OPENFIGI");
    assertThat(resolution.localTicker()).isNull();
  }

  @Test
  void usListingWithKnownExchangeDoesNotSpendAMassiveCall() {
    when(openFigi.map(List.of(ticker("CRCL", "US"))))
        .thenReturn(List.of(found("BBG01T61V2V3", "BBG01T61V3Q7", "CRCL", "US")));

    Resolution resolution = resolver.resolve(new ListingKey("CRCL", "US", "XNYS", "USD"));

    assertThat(resolution.mic()).isEqualTo("XNYS");
    verify(massive, never()).lookup(any());
  }

  @Test
  void sicListingWithADifferentLocalTickerIsFoundThroughTheShareClass() {
    when(openFigi.map(List.of(ticker("MELI", "MM"))))
        .thenReturn(List.of(MappingOutcome.notFound()));
    when(openFigi.map(List.of(ticker("MELI", "US"))))
        .thenReturn(List.of(found(MELI_US, MELI_SHARE_CLASS, "MELI", "US")));
    when(openFigi.map(List.of(new MappingQuery(IdType.SHARE_CLASS_FIGI, MELI_SHARE_CLASS, "MM"))))
        .thenReturn(List.of(found(MELI_MM, MELI_SHARE_CLASS, "MELIN", "MM")));

    Resolution resolution = resolver.resolve(new ListingKey("MELI", "MM", "XMEX", "MXN"));

    assertThat(resolution.outcome()).isEqualTo(Outcome.RESOLVED);
    assertThat(resolution.compositeFigi()).isEqualTo(MELI_MM);
    assertThat(resolution.shareClassFigi()).isEqualTo(MELI_SHARE_CLASS);
    assertThat(resolution.localTicker()).isEqualTo("MELIN");
    assertThat(resolution.mic()).isEqualTo("XMEX");
    assertThat(resolution.quoteCurrency()).isEqualTo("MXN");
    verify(massive, never()).lookup(any());
  }

  @Test
  void londonListingIsResolvedDirectly() {
    when(openFigi.map(List.of(ticker("SYNT", "LN"))))
        .thenReturn(List.of(found("BBG000BF6R70", "BBG001S63S53", "SYNT", "LN")));

    Resolution resolution = resolver.resolve(new ListingKey("SYNT", "LN", null, null));

    assertThat(resolution.compositeFigi()).isEqualTo("BBG000BF6R70");
    assertThat(resolution.mic()).isEqualTo("XLON");
    assertThat(resolution.quoteCurrency()).isEqualTo("GBX");
  }

  @Test
  void massiveIsTheUsFallbackWhenOpenFigiDoesNotKnowTheTicker() {
    when(openFigi.map(anyList())).thenReturn(List.of(MappingOutcome.notFound()));
    when(massive.lookup("NEWCO"))
        .thenReturn(
            new ReferenceOutcome(
                ReferenceStatus.FOUND, "BBG0COMPOSIT", "BBG0SHARECLS", "XNAS", "N"));

    Resolution resolution = resolver.resolve(new ListingKey("NEWCO", "US", null, "USD"));

    assertThat(resolution.outcome()).isEqualTo(Outcome.RESOLVED);
    assertThat(resolution.source()).isEqualTo("MASSIVE");
    assertThat(resolution.compositeFigi()).isEqualTo("BBG0COMPOSIT");
  }

  @Test
  void delistedUsTickerUnknownEverywhereIsNotFound() {
    when(openFigi.map(anyList())).thenReturn(List.of(MappingOutcome.notFound()));
    when(massive.lookup("SYNT")).thenReturn(ReferenceOutcome.notFound());

    Resolution resolution = resolver.resolve(new ListingKey("SYNT", "US", null, "USD"));

    assertThat(resolution.outcome()).isEqualTo(Outcome.NOT_FOUND);
    assertThat(resolution.source()).isNull();
  }

  @Test
  void providerErrorWithoutAnswerIsAnErrorSoItIsRetriedSoon() {
    when(openFigi.map(anyList())).thenReturn(List.of(MappingOutcome.error()));
    when(massive.lookup("MELI")).thenReturn(ReferenceOutcome.notFound());

    assertThat(resolver.resolve(new ListingKey("MELI", "US", null, "USD")).outcome())
        .isEqualTo(Outcome.ERROR);
  }

  @Test
  void withoutMassiveTheUsListingStillResolvesWithoutExchange() {
    ListingIdentityResolver openFigiOnly = new ListingIdentityResolver(openFigi, null);
    when(openFigi.map(List.of(ticker("MELI", "US"))))
        .thenReturn(List.of(found(MELI_US, MELI_SHARE_CLASS, "MELI", "US")));

    Resolution resolution = openFigiOnly.resolve(new ListingKey("MELI", "US", null, "USD"));

    assertThat(resolution.outcome()).isEqualTo(Outcome.RESOLVED);
    assertThat(resolution.mic()).isNull();
  }

  @Test
  void batchKeepsOneResolutionPerKeyInOrder() {
    when(openFigi.map(List.of(ticker("MELI", "US"), ticker("SYNT", "LN"))))
        .thenReturn(
            List.of(
                found(MELI_US, MELI_SHARE_CLASS, "MELI", "US"),
                found("BBG000BF6R70", "BBG001S63S53", "SYNT", "LN")));

    List<Resolution> resolutions =
        resolver.resolveAll(
            List.of(
                new ListingKey("MELI", "US", "XNAS", "USD"),
                new ListingKey("SYNT", "LN", "XLON", "GBX")));

    assertThat(resolutions)
        .extracting(Resolution::compositeFigi)
        .containsExactly(MELI_US, "BBG000BF6R70");
  }

  private static MappingQuery ticker(String ticker, String exch) {
    return new MappingQuery(IdType.TICKER, ticker, exch);
  }

  private static MappingOutcome found(
      String composite, String shareClass, String ticker, String exch) {
    return MappingOutcome.found(
        new InstrumentIdentity(
            composite, shareClass, "Common Stock", "Equity", "NAME", ticker, exch));
  }
}
