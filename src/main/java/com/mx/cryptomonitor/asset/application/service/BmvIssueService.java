package com.mx.cryptomonitor.asset.application.service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.mx.cryptomonitor.asset.application.port.in.BmvIssueQueryPort;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.IdType;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingOutcome;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingQuery;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingStatus;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;

import lombok.extern.slf4j.Slf4j;

/**
 * Referencia de EUA de una clave de la BMV (ADR-0032 D6). La serie sola no dice si un valor es del
 * SIC: {@code MELIN} lo es y {@code BIMBOA} no.
 *
 * <p>Regla, verificada en vivo contra OpenFIGI el 2026-11-21: es del SIC si el listado en EUA de la
 * misma clase de acción tiene por ticker el inicio de la clave (la emisora). {@code MELIN} → {@code
 * MELI}, {@code NVDA*} → {@code NVDA}; en cambio {@code BIMBOA} → {@code GRBMF}, {@code FMTY14} →
 * {@code FMTYF}, {@code AMXB} → {@code AMXOF} (OTC, otro ticker): sin referencia.
 *
 * <p>La respuesta no cambia, así que se recuerda en memoria. Si OpenFIGI falla o está apagado
 * ({@code listing-identity.enabled=false}) responde vacío y no se recuerda.
 */
@Slf4j
public class BmvIssueService implements BmvIssueQueryPort {

  private static final String STAR_SERIES = "*";
  private static final int MAX_REMEMBERED = 5_000;

  private final InstrumentIdentityPort openFigi;
  private final boolean providerEnabled;
  private final Map<String, Optional<String>> referenceByBoardKey = new ConcurrentHashMap<>();

  public BmvIssueService(InstrumentIdentityPort openFigi, boolean providerEnabled) {
    this.openFigi = openFigi;
    this.providerEnabled = providerEnabled;
  }

  @Override
  public Optional<String> referenceTicker(String bmvTicker) {
    String boardKey = boardKey(bmvTicker);
    if (boardKey.isEmpty()) {
      return Optional.empty();
    }
    Optional<String> known = referenceByBoardKey.get(boardKey);
    if (known != null) {
      return known;
    }
    if (!providerEnabled) {
      return Optional.empty();
    }
    Optional<Optional<String>> verified = lookUp(boardKey);
    if (verified.isEmpty()) {
      log.warn("No se pudo verificar la referencia de EUA de {} en la BMV", boardKey);
      return Optional.empty();
    }
    if (referenceByBoardKey.size() < MAX_REMEMBERED) {
      referenceByBoardKey.put(boardKey, verified.get());
    }
    return verified.get();
  }

  /** Vacío = no se pudo saber (error); presente = la respuesta, que puede ser "sin referencia". */
  private Optional<Optional<String>> lookUp(String boardKey) {
    // La serie única se publica con asterisco (NVDA*, WALMEX*); se prueba con y sin él.
    MappingOutcome local = mapTicker(boardKey);
    if (local.status() == MappingStatus.NOT_FOUND) {
      local = mapTicker(boardKey + STAR_SERIES);
    }
    if (local.status() == MappingStatus.ERROR) {
      return Optional.empty();
    }
    if (local.status() == MappingStatus.NOT_FOUND
        || local.identity() == null
        || isBlank(local.identity().shareClassFigi())) {
      return Optional.of(Optional.empty());
    }

    MappingOutcome us =
        first(
            openFigi.map(
                List.of(
                    new MappingQuery(
                        IdType.SHARE_CLASS_FIGI,
                        local.identity().shareClassFigi(),
                        ListingMarkets.US))));
    if (us.status() == MappingStatus.ERROR) {
      return Optional.empty();
    }
    if (us.status() != MappingStatus.FOUND || us.identity() == null) {
      return Optional.of(Optional.empty());
    }
    String usTicker = normalize(us.identity().ticker());
    return Optional.of(
        !usTicker.isEmpty() && boardKey.startsWith(usTicker)
            ? Optional.of(usTicker)
            : Optional.empty());
  }

  private MappingOutcome mapTicker(String ticker) {
    return first(openFigi.map(List.of(new MappingQuery(IdType.TICKER, ticker, ListingMarkets.MX))));
  }

  private static String boardKey(String bmvTicker) {
    String key = normalize(bmvTicker);
    return key.endsWith(STAR_SERIES) ? key.substring(0, key.length() - 1) : key;
  }

  private static MappingOutcome first(List<MappingOutcome> outcomes) {
    return outcomes == null || outcomes.isEmpty() || outcomes.get(0) == null
        ? MappingOutcome.error()
        : outcomes.get(0);
  }

  private static String normalize(String value) {
    return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
