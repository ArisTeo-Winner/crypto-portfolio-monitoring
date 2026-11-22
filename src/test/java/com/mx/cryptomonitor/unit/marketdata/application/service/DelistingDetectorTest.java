package com.mx.cryptomonitor.unit.marketdata.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.asset.application.port.in.SecurityStatusPort;
import com.mx.cryptomonitor.marketdata.application.port.out.DelistedSymbolPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort.ListingLookup;
import com.mx.cryptomonitor.marketdata.application.service.DelistingDetector;
import com.mx.cryptomonitor.marketdata.domain.exception.ExternalProviderRateLimitException;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Detección de bajas en bolsa (ADR-0040 F1). El executor corre en el mismo hilo. */
@ExtendWith(MockitoExtension.class)
class DelistingDetectorTest {

  private static final LocalDate SYNTEL_DELISTED = LocalDate.of(2018, 10, 10);

  @Mock private TickerReferencePort reference;
  @Mock private DelistedSymbolPort store;
  @Mock private SecurityStatusPort catalog;

  private SimpleMeterRegistry meterRegistry;
  private DelistingDetector detector;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    detector = detectorWith(Runnable::run);
  }

  @Test
  void delistedTickerStopsBeingQuotedAndTheCatalogRecordsTheDate() {
    when(store.claimCheck("SYNT")).thenReturn(true);
    when(reference.lookup("SYNT")).thenReturn(ListingLookup.delisted(SYNTEL_DELISTED));

    detector.suspect("synt");

    verify(store).markDelisted("SYNT", SYNTEL_DELISTED);
    verify(catalog).markDelisted("SYNT", SYNTEL_DELISTED);
    assertThat(checks("delisted")).isEqualTo(1.0);
  }

  @Test
  void activeTickerIsLeftAloneAndKeepsItsCheckReservation() {
    when(store.claimCheck("AAPL")).thenReturn(true);
    when(reference.lookup("AAPL")).thenReturn(ListingLookup.active());

    detector.suspect("AAPL");

    verify(store, never()).markDelisted(any(), any());
    verify(store, never()).releaseCheck(any());
    verifyNoInteractions(catalog);
    assertThat(checks("active")).isEqualTo(1.0);
  }

  @Test
  void tickerUnknownToTheReferenceIsNotADelisting() {
    when(store.claimCheck("CETES91")).thenReturn(true);
    when(reference.lookup("CETES91")).thenReturn(ListingLookup.notFound());

    detector.suspect("CETES91");

    verify(store, never()).markDelisted(any(), any());
    verifyNoInteractions(catalog);
  }

  @Test
  void recentlyCheckedTickerIsNotAskedAgain() {
    when(store.claimCheck("SYNT")).thenReturn(false);

    detector.suspect("SYNT");

    verifyNoInteractions(reference, catalog);
  }

  @Test
  void referenceFailureReleasesTheReservationSoItIsRetriedLater() {
    when(store.claimCheck("SYNT")).thenReturn(true);
    when(reference.lookup("SYNT"))
        .thenThrow(new ExternalProviderRateLimitException("massive", "429"));

    detector.suspect("SYNT");

    verify(store).releaseCheck("SYNT");
    verify(store, never()).markDelisted(any(), any());
    assertThat(checks("error")).isEqualTo(1.0);
  }

  @Test
  void catalogFailureDoesNotUndoTheQuoteStop() {
    when(store.claimCheck("SYNT")).thenReturn(true);
    when(reference.lookup("SYNT")).thenReturn(ListingLookup.delisted(SYNTEL_DELISTED));
    doThrow(new IllegalStateException("db down"))
        .when(catalog)
        .markDelisted("SYNT", SYNTEL_DELISTED);

    detector.suspect("SYNT");

    verify(store).markDelisted("SYNT", SYNTEL_DELISTED);
  }

  @Test
  void textThatIsNotATickerIsIgnored() {
    detector.suspect("drop table; --");
    detector.suspect("   ");

    verifyNoInteractions(store, reference, catalog);
    assertThat(detector.isDelisted("drop table; --")).isFalse();
  }

  @Test
  void fullQueueDropsTheCheckWithoutFailingTheQuote() {
    Executor full =
        task -> {
          throw new RejectedExecutionException("queue full");
        };

    detectorWith(full).suspect("SYNT");

    verifyNoInteractions(store, reference, catalog);
    assertThat(checks("rejected")).isEqualTo(1.0);
  }

  @Test
  void isDelistedReadsTheStoreWithTheCanonicalSymbol() {
    when(store.isDelisted("SYNT")).thenReturn(true);

    assertThat(detector.isDelisted(" synt ")).isTrue();
  }

  private DelistingDetector detectorWith(Executor executor) {
    return new DelistingDetector(reference, store, catalog, executor, meterRegistry);
  }

  private double checks(String result) {
    return meterRegistry
        .get("marketdata.quote.delisting.checks")
        .tag("result", result)
        .counter()
        .count();
  }
}
