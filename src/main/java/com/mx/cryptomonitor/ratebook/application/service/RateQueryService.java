package com.mx.cryptomonitor.ratebook.application.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.application.port.out.RatebookSharedCachePort;
import com.mx.cryptomonitor.ratebook.domain.model.BrokerAliasEntity;
import com.mx.cryptomonitor.ratebook.domain.model.PublishedSnapshot;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Status;
import com.mx.cryptomonitor.ratebook.domain.repository.BrokerAliasRepository;
import com.mx.cryptomonitor.ratebook.domain.repository.RatebookPublicationRepository;

/**
 * Lectura del tarifario vigente con caché de tres niveles (ADR-0047 D7): memoria de la instancia →
 * Redis → PostgreSQL.
 *
 * <p>La memoria guarda <b>solo contenido inmutable por id</b>, que nunca queda viejo. El puntero
 * "versión vigente" vive en Redis (compartido) y su copia local vence en pocos segundos: un evento
 * en proceso solo llega a la instancia que publicó.
 */
@Service
public class RateQueryService implements RateQueryPort {

  private static final int MAX_SNAPSHOTS_IN_MEMORY = 128;
  // El ámbito llega del usuario (fee-quote): sin tope, cada nombre de broker distinto dejaría una
  // entrada para siempre.
  private static final int MAX_POINTERS_IN_MEMORY = 256;
  private static final String ANY = "ANY";

  private final RatebookPublicationRepository publications;
  private final BrokerAliasRepository aliases;
  private final RatebookSharedCachePort shared;
  private final Clock clock;
  private final Duration pointerTtl;

  private final Map<UUID, PublishedSnapshot> snapshots =
      Collections.synchronizedMap(
          new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<UUID, PublishedSnapshot> eldest) {
              return size() > MAX_SNAPSHOTS_IN_MEMORY;
            }
          });
  private final Map<String, LocalPointer> pointers =
      Collections.synchronizedMap(
          new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, LocalPointer> eldest) {
              return size() > MAX_POINTERS_IN_MEMORY;
            }
          });

  public RateQueryService(
      RatebookPublicationRepository publications,
      BrokerAliasRepository aliases,
      RatebookSharedCachePort shared,
      Clock clock,
      @Value("${ratebook.cache.current-pointer-ttl:PT60S}") Duration pointerTtl) {
    this.publications = publications;
    this.aliases = aliases;
    this.shared = shared;
    this.clock = clock;
    this.pointerTtl = pointerTtl;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<TaxRuleView> taxRule(
      String jurisdiction,
      String concept,
      String region,
      String counterparty,
      String condition,
      LocalDate date) {
    Optional<PublishedSnapshot> snapshot = current(RatebookKind.TAX_RULES, norm(jurisdiction));
    if (snapshot.isEmpty() || date == null) {
      return Optional.empty();
    }
    String c = norm(concept);
    String r = norm(region) == null ? "GENERAL" : norm(region);
    // Primero la regla exacta; después la general (ANY) en contraparte y condición.
    for (String cp : candidates(norm(counterparty))) {
      for (String cond : candidates(norm(condition))) {
        Optional<TaxRuleView> match =
            snapshot.get().taxRules().stream()
                .filter(t -> t.concept().equals(c) && t.region().equals(r))
                .filter(t -> t.counterparty().equals(cp) && t.condition().equals(cond))
                .filter(t -> validOn(t.validFrom(), t.validTo(), date))
                .findFirst();
        if (match.isPresent()) {
          return match;
        }
      }
    }
    return Optional.empty();
  }

  @Override
  @Transactional(readOnly = true)
  public List<FeeRuleView> feeSchedule(
      String broker,
      String plan,
      String market,
      String instrument,
      String side,
      String liquidityRole,
      LocalDate date) {
    Optional<String> code = resolveBroker(broker);
    if (code.isEmpty() || date == null) {
      return List.of();
    }
    Optional<PublishedSnapshot> snapshot = current(RatebookKind.BROKER_FEES, code.get());
    if (snapshot.isEmpty()) {
      return List.of();
    }
    String p = norm(plan);
    String m = norm(market);
    List<String> instruments = candidates(norm(instrument));
    List<String> sides = candidates(norm(side));
    List<String> roles = candidates(norm(liquidityRole));
    return snapshot.get().feeRules().stream()
        .filter(f -> f.planCode().equals(p) && f.market().equals(m))
        .filter(f -> instruments.contains(f.instrument()))
        .filter(f -> sides.contains(f.side()))
        .filter(f -> roles.contains(f.liquidityRole()))
        .filter(f -> validOn(f.validFrom(), f.validTo(), date))
        .toList();
  }

  @Override
  @Transactional(readOnly = true)
  public List<PlanView> plans(String broker) {
    return resolveBroker(broker)
        .flatMap(code -> current(RatebookKind.BROKER_FEES, code))
        .map(PublishedSnapshot::plans)
        .orElse(List.of());
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<String> resolveBroker(String nameOrAlias) {
    String key = norm(nameOrAlias);
    if (key == null) {
      return Optional.empty();
    }
    return aliases.findById(key).map(BrokerAliasEntity::getBrokerCode).or(() -> Optional.of(key));
  }

  /** Lo llama el listener del outbox al publicar o retirar una versión. */
  public void evict(RatebookKind kind, String scope) {
    pointers.remove(pointerKey(kind, scope));
    shared.evictCurrentPointer(kind, scope);
  }

  // ── Caché ───────────────────────────────────────────────────────────────────

  private Optional<PublishedSnapshot> current(RatebookKind kind, String scope) {
    if (scope == null) {
      return Optional.empty();
    }
    return currentId(kind, scope).flatMap(this::snapshot);
  }

  private Optional<UUID> currentId(RatebookKind kind, String scope) {
    String key = pointerKey(kind, scope);
    LocalPointer local = pointers.get(key);
    Instant now = clock.instant();
    if (local != null && local.expiresAt().isAfter(now)) {
      return local.publicationId();
    }
    Optional<UUID> id =
        shared
            .currentPointer(kind, scope)
            .orElseGet(
                () -> {
                  Optional<UUID> fromDb =
                      publications
                          .findByKindAndScopeKeyAndStatus(kind, scope, Status.PUBLISHED)
                          .map(p -> p.getId());
                  shared.putCurrentPointer(kind, scope, fromDb.orElse(null));
                  return fromDb;
                });
    pointers.put(key, new LocalPointer(id, now.plus(pointerTtl)));
    return id;
  }

  private Optional<PublishedSnapshot> snapshot(UUID publicationId) {
    PublishedSnapshot inMemory = snapshots.get(publicationId);
    if (inMemory != null) {
      return Optional.of(inMemory);
    }
    Optional<PublishedSnapshot> loaded =
        shared
            .snapshot(publicationId)
            .or(
                () -> {
                  Optional<PublishedSnapshot> fromDb =
                      publications.findById(publicationId).map(PublishedSnapshot::of);
                  fromDb.ifPresent(shared::putSnapshot);
                  return fromDb;
                });
    loaded.ifPresent(s -> snapshots.put(publicationId, s));
    return loaded;
  }

  private record LocalPointer(Optional<UUID> publicationId, Instant expiresAt) {}

  private static String pointerKey(RatebookKind kind, String scope) {
    return kind.name() + ":" + scope;
  }

  private static boolean validOn(LocalDate from, LocalDate to, LocalDate date) {
    return !date.isBefore(from) && (to == null || date.isBefore(to));
  }

  private static List<String> candidates(String value) {
    return value == null || ANY.equals(value) ? List.of(ANY) : List.of(value, ANY);
  }

  private static String norm(String value) {
    return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
  }
}
