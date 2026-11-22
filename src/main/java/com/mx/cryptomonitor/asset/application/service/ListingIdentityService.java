package com.mx.cryptomonitor.asset.application.service;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;

import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.ListingKey;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.Outcome;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver.Resolution;
import com.mx.cryptomonitor.asset.domain.model.FigiStatus;
import com.mx.cryptomonitor.asset.domain.model.SecurityListingEntity;
import com.mx.cryptomonitor.asset.domain.repository.SecurityListingRepository;
import com.mx.cryptomonitor.shared.event.ListingIdentityResolvedEvent;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Identidad de listados (ADR-0040 F2): mantiene {@code security_listing} y publica {@link
 * ListingIdentityResolvedEvent} cuando un listado queda resuelto, para que {@code transaction}
 * selle sus operaciones.
 *
 * <p>Reintentos: un error del proveedor deja el estado como estaba y se reintenta en {@code
 * errorRetry}; "nadie lo conoce" lo deja {@code UNRESOLVED} con espera creciente (1, 2, 4… días,
 * hasta {@code maxBackoff}). El FIGI no cambia: un listado resuelto no se vuelve a consultar.
 */
@Slf4j
public class ListingIdentityService implements ListingIdentityQueryPort {

  // Misma forma de ticker que marketdata (ADR-0035): no se manda texto arbitrario a los
  // proveedores.
  private static final Pattern TICKER = Pattern.compile("^[A-Z0-9][A-Z0-9.\\-]{0,19}$");
  private static final List<String> ELIGIBLE_TYPES = List.of("STOCK", "ETF");
  static final String METRIC = "asset.listing.identity.resolutions";

  private final SecurityListingRepository repository;
  private final ListingIdentityResolver resolver;
  private final ApplicationEventPublisher events;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final Duration errorRetry;
  private final Duration maxBackoff;

  public ListingIdentityService(
      SecurityListingRepository repository,
      ListingIdentityResolver resolver,
      ApplicationEventPublisher events,
      MeterRegistry meterRegistry,
      Clock clock,
      Duration errorRetry,
      Duration maxBackoff) {
    this.repository = repository;
    this.resolver = resolver;
    this.events = events;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.errorRetry = errorRetry;
    this.maxBackoff = maxBackoff;
  }

  @Override
  public Optional<ListingIdentity> findResolved(String symbol, String exchange, String currency) {
    String ticker = canonical(symbol);
    Optional<String> code = ListingMarkets.compositeCode(exchange, currency);
    if (ticker == null || code.isEmpty()) {
      return Optional.empty();
    }
    return repository
        .findByTickerAndCompositeCode(ticker, code.get())
        .filter(l -> l.getFigiStatus() == FigiStatus.RESOLVED)
        .map(ListingIdentityService::toIdentity);
  }

  @Override
  public Map<String, String> findLocalTickers(String compositeCode, Collection<String> symbols) {
    if (compositeCode == null || symbols == null || symbols.isEmpty()) {
      return Map.of();
    }
    List<String> tickers =
        symbols.stream()
            .map(ListingIdentityService::canonical)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    if (tickers.isEmpty()) {
      return Map.of();
    }
    Map<String, String> localTickers = new HashMap<>();
    for (SecurityListingEntity listing :
        repository.findByCompositeCodeAndTickerInAndLocalTickerIsNotNull(compositeCode, tickers)) {
      if (listing.getFigiStatus() == FigiStatus.RESOLVED && !listing.getLocalTicker().isBlank()) {
        localTickers.put(listing.getTicker(), listing.getLocalTicker());
      }
    }
    return localTickers;
  }

  /**
   * Atiende el pedido de una operación: si el listado ya está resuelto, vuelve a anunciarlo (las
   * operaciones nuevas se sellan con él); si no, lo resuelve cuando le toca. Llama a proveedores:
   * debe correr fuera del hilo de la petición.
   */
  public void request(String symbol, String assetType, String exchange, String currency) {
    if (assetType == null || !ELIGIBLE_TYPES.contains(assetType.toUpperCase(Locale.ROOT))) {
      return;
    }
    String ticker = canonical(symbol);
    Optional<String> code = ListingMarkets.compositeCode(exchange, currency);
    if (ticker == null || code.isEmpty()) {
      return;
    }
    SecurityListingEntity listing = findOrCreate(ticker, code.get(), exchange, currency);
    if (listing.getFigiStatus() == FigiStatus.RESOLVED) {
      announce(listing);
      return;
    }
    if (!isDue(listing)) {
      return;
    }
    apply(listing, resolver.resolve(keyOf(listing, exchange, currency)));
  }

  /** Reintenta en lote los listados pendientes a los que ya les toca. */
  public int retryDue() {
    List<SecurityListingEntity> due =
        repository.findDue(
            EnumSet.of(FigiStatus.PENDING, FigiStatus.UNRESOLVED), OffsetDateTime.now(clock));
    if (due.isEmpty()) {
      return 0;
    }
    List<ListingKey> keys = new ArrayList<>(due.size());
    for (SecurityListingEntity listing : due) {
      keys.add(keyOf(listing, null, listing.getQuoteCurrency()));
    }
    List<Resolution> resolutions = resolver.resolveAll(keys);
    int resolved = 0;
    for (int i = 0; i < due.size(); i++) {
      if (apply(due.get(i), resolutions.get(i)) == FigiStatus.RESOLVED) {
        resolved++;
      }
    }
    log.info("Identidad de listados: {} de {} pendientes resueltos", resolved, due.size());
    return resolved;
  }

  private SecurityListingEntity findOrCreate(
      String ticker, String code, String exchange, String currency) {
    Optional<SecurityListingEntity> existing =
        repository.findByTickerAndCompositeCode(ticker, code);
    if (existing.isPresent()) {
      return existing.get();
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    SecurityListingEntity created =
        SecurityListingEntity.builder()
            .ticker(ticker)
            .compositeCode(code)
            .mic(ListingMarkets.mic(exchange, currency).orElse(null))
            .quoteCurrency(ListingMarkets.quoteCurrency(code, currency).orElse(null))
            .figiStatus(FigiStatus.PENDING)
            .createdAt(now)
            .updatedAt(now)
            .build();
    try {
      return repository.saveAndFlush(created);
    } catch (DataIntegrityViolationException race) {
      return repository.findByTickerAndCompositeCode(ticker, code).orElseThrow(() -> race);
    }
  }

  private FigiStatus apply(SecurityListingEntity listing, Resolution resolution) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    listing.setAttempts(listing.getAttempts() + 1);
    listing.setUpdatedAt(now);
    meterRegistry.counter(METRIC, "outcome", resolution.outcome().name()).increment();

    if (resolution.outcome() == Outcome.RESOLVED) {
      listing.setFigiStatus(FigiStatus.RESOLVED);
      listing.setCompositeFigi(resolution.compositeFigi());
      listing.setShareClassFigi(resolution.shareClassFigi());
      if (resolution.mic() != null) {
        listing.setMic(resolution.mic());
      }
      if (resolution.quoteCurrency() != null) {
        listing.setQuoteCurrency(resolution.quoteCurrency());
      }
      listing.setLocalTicker(resolution.localTicker());
      listing.setName(resolution.name());
      listing.setSource(resolution.source());
      listing.setResolvedAt(now);
      listing.setNextAttemptAt(null);
      repository.save(listing);
      log.info(
          "Listado {}/{} resuelto por {}: composite={} shareClass={} mic={}",
          listing.getTicker(),
          listing.getCompositeCode(),
          resolution.source(),
          resolution.compositeFigi(),
          resolution.shareClassFigi(),
          listing.getMic());
      announce(listing);
      return FigiStatus.RESOLVED;
    }

    if (resolution.outcome() == Outcome.NOT_FOUND) {
      listing.setFigiStatus(FigiStatus.UNRESOLVED);
      listing.setNextAttemptAt(now.plus(backoff(listing.getAttempts())));
      log.info(
          "Ningun proveedor identifica el listado {}/{}; se reintenta el {}",
          listing.getTicker(),
          listing.getCompositeCode(),
          listing.getNextAttemptAt().toLocalDate());
    } else {
      listing.setNextAttemptAt(now.plus(errorRetry));
    }
    repository.save(listing);
    return listing.getFigiStatus();
  }

  private void announce(SecurityListingEntity listing) {
    events.publishEvent(
        new ListingIdentityResolvedEvent(
            listing.getTicker(),
            listing.getCompositeCode(),
            listing.getMic(),
            listing.getQuoteCurrency(),
            listing.getCompositeFigi(),
            listing.getShareClassFigi(),
            listing.getLocalTicker()));
  }

  private boolean isDue(SecurityListingEntity listing) {
    return listing.getNextAttemptAt() == null
        || !listing.getNextAttemptAt().isAfter(OffsetDateTime.now(clock));
  }

  Duration backoff(int attempts) {
    int exponent = Math.min(Math.max(attempts - 1, 0), 16);
    Duration wait = Duration.ofDays(1L << exponent);
    return wait.compareTo(maxBackoff) > 0 ? maxBackoff : wait;
  }

  private static ListingKey keyOf(SecurityListingEntity listing, String exchange, String currency) {
    String micHint =
        listing.getMic() != null
            ? listing.getMic()
            : ListingMarkets.mic(exchange, currency).orElse(null);
    return new ListingKey(
        listing.getTicker(),
        listing.getCompositeCode(),
        micHint,
        currency != null ? currency : listing.getQuoteCurrency());
  }

  private static ListingIdentity toIdentity(SecurityListingEntity listing) {
    return new ListingIdentity(
        listing.getCompositeCode(),
        listing.getMic(),
        listing.getQuoteCurrency(),
        listing.getCompositeFigi(),
        listing.getShareClassFigi());
  }

  private static String canonical(String symbol) {
    if (symbol == null) {
      return null;
    }
    String ticker = symbol.trim().toUpperCase(Locale.ROOT);
    return TICKER.matcher(ticker).matches() ? ticker : null;
  }
}
