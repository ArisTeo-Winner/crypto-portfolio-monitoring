package com.mx.cryptomonitor.unit.asset.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort.ListingIdentity;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.ListingKey;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.Outcome;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.Resolution;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityService;
import com.mx.cryptomonitor.asset.domain.model.FigiStatus;
import com.mx.cryptomonitor.asset.domain.model.SecurityListingEntity;
import com.mx.cryptomonitor.asset.domain.repository.SecurityListingRepository;
import com.mx.cryptomonitor.shared.event.ListingIdentityResolvedEvent;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Estado y reintentos de la identidad de listados (ADR-0040 F2). */
@ExtendWith(MockitoExtension.class)
class ListingIdentityServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-20T20:00:00Z");

  @Mock private SecurityListingRepository repository;
  @Mock private ListingIdentityResolver resolver;
  @Mock private ApplicationEventPublisher events;

  private ListingIdentityService service;

  @BeforeEach
  void setUp() {
    service =
        new ListingIdentityService(
            repository,
            resolver,
            events,
            new SimpleMeterRegistry(),
            Clock.fixed(NOW, ZoneOffset.UTC),
            Duration.ofHours(1),
            Duration.ofDays(30));
    lenient().when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
  }

  @Test
  void localTickersComeOnlyFromResolvedListingsThatHaveOne() {
    when(repository.findByCompositeCodeAndTickerInAndLocalTickerIsNotNull(
            "MM", List.of("MELI", "NVDA")))
        .thenReturn(
            List.of(
                SecurityListingEntity.builder()
                    .ticker("MELI")
                    .compositeCode("MM")
                    .localTicker("MELIN")
                    .figiStatus(FigiStatus.RESOLVED)
                    .build(),
                SecurityListingEntity.builder()
                    .ticker("NVDA")
                    .compositeCode("MM")
                    .localTicker("NVDA*")
                    .figiStatus(FigiStatus.UNRESOLVED)
                    .build()));

    // "walmex*" no tiene forma de ticker y ni siquiera se consulta
    assertThat(service.findLocalTickers("MM", List.of(" meli", "NVDA", "walmex*")))
        .containsExactlyEntriesOf(java.util.Map.of("MELI", "MELIN"));
  }

  @Test
  void newSicListingIsCreatedResolvedAndAnnounced() {
    when(repository.findByTickerAndCompositeCode("MELI", "MM")).thenReturn(Optional.empty());
    when(resolver.resolve(new ListingKey("MELI", "MM", "XMEX", "MXN")))
        .thenReturn(
            new Resolution(
                Outcome.RESOLVED,
                "BBG000K2KZP5",
                "BBG001SM32G3",
                "XMEX",
                "MXN",
                "MELIN",
                "MERCADOLIBRE INC",
                "OPENFIGI"));

    service.request(" meli ", "STOCK", null, "MXN");

    ArgumentCaptor<SecurityListingEntity> saved =
        ArgumentCaptor.forClass(SecurityListingEntity.class);
    verify(repository).save(saved.capture());
    assertThat(saved.getValue().getFigiStatus()).isEqualTo(FigiStatus.RESOLVED);
    assertThat(saved.getValue().getLocalTicker()).isEqualTo("MELIN");
    assertThat(saved.getValue().getAttempts()).isEqualTo(1);
    verify(events)
        .publishEvent(
            new ListingIdentityResolvedEvent(
                "MELI", "MM", "XMEX", "MXN", "BBG000K2KZP5", "BBG001SM32G3", "MELIN"));
  }

  @Test
  void resolvedListingIsAnnouncedAgainWithoutAskingProviders() {
    when(repository.findByTickerAndCompositeCode("MELI", "US"))
        .thenReturn(Optional.of(resolved("MELI", "US", "XNAS", "BBG000GQPB11")));

    service.request("MELI", "STOCK", null, "USD");

    verifyNoInteractions(resolver);
    verify(events)
        .publishEvent(
            new ListingIdentityResolvedEvent(
                "MELI", "US", "XNAS", "USD", "BBG000GQPB11", "BBG001SM32G3"));
  }

  @Test
  void unknownListingWaitsLongerAfterEachAttempt() {
    SecurityListingEntity listing = pending("SYNT", "US");
    listing.setAttempts(2);
    when(repository.findByTickerAndCompositeCode("SYNT", "US")).thenReturn(Optional.of(listing));
    when(resolver.resolve(any())).thenReturn(notFound(Outcome.NOT_FOUND));

    service.request("SYNT", "STOCK", null, "USD");

    assertThat(listing.getFigiStatus()).isEqualTo(FigiStatus.UNRESOLVED);
    assertThat(listing.getAttempts()).isEqualTo(3);
    assertThat(listing.getNextAttemptAt()).isEqualTo(now().plusDays(4));
    verify(events, never()).publishEvent(any());
  }

  @Test
  void providerErrorIsRetriedWithinTheHour() {
    SecurityListingEntity listing = pending("MELI", "US");
    when(repository.findByTickerAndCompositeCode("MELI", "US")).thenReturn(Optional.of(listing));
    when(resolver.resolve(any())).thenReturn(notFound(Outcome.ERROR));

    service.request("MELI", "STOCK", null, "USD");

    assertThat(listing.getFigiStatus()).isEqualTo(FigiStatus.PENDING);
    assertThat(listing.getNextAttemptAt()).isEqualTo(now().plusHours(1));
  }

  @Test
  void listingNotYetDueIsNotAskedAgain() {
    SecurityListingEntity listing = pending("SYNT", "US");
    listing.setFigiStatus(FigiStatus.UNRESOLVED);
    listing.setNextAttemptAt(now().plusDays(2));
    when(repository.findByTickerAndCompositeCode("SYNT", "US")).thenReturn(Optional.of(listing));

    service.request("SYNT", "STOCK", null, "USD");

    verifyNoInteractions(resolver, events);
  }

  @Test
  void cryptoBondsUnknownMarketsAndNonTickersAreIgnored() {
    service.request("BTC", "CRYPTO", null, "USD");
    service.request("CETES91", "GOVERNMENT_BOND", null, "MXN");
    service.request("BABA", "STOCK", null, "CNY");
    service.request("drop table; --", "STOCK", null, "USD");

    verifyNoInteractions(repository, resolver, events);
  }

  @Test
  void backoffDoublesUpToTheCap() {
    assertThat(backoff(1)).isEqualTo(Duration.ofDays(1));
    assertThat(backoff(4)).isEqualTo(Duration.ofDays(8));
    assertThat(backoff(10)).isEqualTo(Duration.ofDays(30));
  }

  @Test
  void findResolvedOnlyReturnsResolvedListingsOfTheOperationMarket() {
    when(repository.findByTickerAndCompositeCode("MELI", "US"))
        .thenReturn(Optional.of(resolved("MELI", "US", "XNAS", "BBG000GQPB11")));
    when(repository.findByTickerAndCompositeCode("MELI", "MM"))
        .thenReturn(Optional.of(pending("MELI", "MM")));

    assertThat(service.findResolved("meli", "NASDAQ", "USD"))
        .contains(new ListingIdentity("US", "XNAS", "USD", "BBG000GQPB11", "BBG001SM32G3"));
    assertThat(service.findResolved("MELI", null, "MXN")).isEmpty();
    assertThat(service.findResolved("MELI", null, "CNY")).isEmpty();
  }

  @Test
  void retryResolvesDueListingsInOneBatch() {
    SecurityListingEntity meli = pending("MELI", "MM");
    meli.setMic("XMEX");
    meli.setQuoteCurrency("MXN");
    SecurityListingEntity synt = pending("SYNT", "US");
    synt.setQuoteCurrency("USD");
    when(repository.findDue(any(), any())).thenReturn(List.of(meli, synt));
    when(resolver.resolveAll(anyList()))
        .thenReturn(
            List.of(
                new Resolution(
                    Outcome.RESOLVED,
                    "BBG000K2KZP5",
                    "BBG001SM32G3",
                    "XMEX",
                    "MXN",
                    "MELIN",
                    null,
                    "OPENFIGI"),
                notFound(Outcome.NOT_FOUND)));

    assertThat(service.retryDue()).isEqualTo(1);

    verify(resolver)
        .resolveAll(
            List.of(
                new ListingKey("MELI", "MM", "XMEX", "MXN"),
                new ListingKey("SYNT", "US", null, "USD")));
    assertThat(meli.getFigiStatus()).isEqualTo(FigiStatus.RESOLVED);
    assertThat(synt.getFigiStatus()).isEqualTo(FigiStatus.UNRESOLVED);
  }

  private Duration backoff(int attempts) {
    SecurityListingEntity listing = pending("X", "US");
    listing.setAttempts(attempts - 1);
    when(repository.findByTickerAndCompositeCode("X", "US")).thenReturn(Optional.of(listing));
    when(resolver.resolve(any())).thenReturn(notFound(Outcome.NOT_FOUND));
    service.request("X", "STOCK", null, "USD");
    return Duration.between(now(), listing.getNextAttemptAt());
  }

  private static OffsetDateTime now() {
    return OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
  }

  private static Resolution notFound(Outcome outcome) {
    return new Resolution(outcome, null, null, null, "USD", null, null, null);
  }

  private static SecurityListingEntity pending(String ticker, String code) {
    return SecurityListingEntity.builder()
        .ticker(ticker)
        .compositeCode(code)
        .figiStatus(FigiStatus.PENDING)
        .createdAt(now())
        .updatedAt(now())
        .build();
  }

  private static SecurityListingEntity resolved(
      String ticker, String code, String mic, String composite) {
    SecurityListingEntity listing = pending(ticker, code);
    listing.setFigiStatus(FigiStatus.RESOLVED);
    listing.setMic(mic);
    listing.setQuoteCurrency("USD");
    listing.setCompositeFigi(composite);
    listing.setShareClassFigi("BBG001SM32G3");
    return listing;
  }
}
