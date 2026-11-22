package com.mx.cryptomonitor.asset.application.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.IdType;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.InstrumentIdentity;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingOutcome;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingQuery;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingStatus;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceOutcome;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort.ReferenceStatus;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;

/**
 * Resuelve la identidad de listados (ADR-0040 F2). Verificado en vivo contra OpenFIGI el
 * 2026-11-20:
 *
 * <ol>
 *   <li>{@code TICKER + exchCode} del mercado compuesto (MELI/US, NVDA/MM no aparece: en el SIC es
 *       {@code NVDA*}; SYNT/LN = Synthomer).
 *   <li>Fuera de EUA, si el ticker no aparece: la clase de acción del listado de EUA ({@code TICKER
 *       + US}) y con ella el listado local ({@code ID_BB_GLOBAL_SHARE_CLASS_LEVEL + MM} → MELIN).
 *       Funciona porque la clase de acción es la misma en todos los mercados.
 *   <li>En EUA, Massive da la bolsa primaria (OpenFIGI lista el valor en todas las bolsas donde se
 *       negocia, no dice cuál es la primaria) y es el respaldo del FIGI.
 * </ol>
 *
 * <p>Sin estado: el servicio decide cuándo reintentar con el {@link Outcome}.
 */
public class ListingIdentityResolver {

  public record ListingKey(
      String ticker, String compositeCode, String micHint, String currencyHint) {}

  public enum Outcome {
    RESOLVED,
    NOT_FOUND,
    /** Algún proveedor falló y nadie lo encontró: se reintenta pronto. */
    ERROR
  }

  public record Resolution(
      Outcome outcome,
      String compositeFigi,
      String shareClassFigi,
      String mic,
      String quoteCurrency,
      String localTicker,
      String name,
      String source) {}

  static final String SOURCE_OPENFIGI = "OPENFIGI";
  static final String SOURCE_MASSIVE = "MASSIVE";

  private final InstrumentIdentityPort openFigi;
  private final UsListingReferencePort usReference;

  /**
   * @param usReference puede ser null si Massive no está configurado
   */
  public ListingIdentityResolver(
      InstrumentIdentityPort openFigi, UsListingReferencePort usReference) {
    this.openFigi = openFigi;
    this.usReference = usReference;
  }

  public Resolution resolve(ListingKey key) {
    return resolveAll(List.of(key)).get(0);
  }

  public List<Resolution> resolveAll(List<ListingKey> keys) {
    if (keys.isEmpty()) {
      return List.of();
    }
    List<MappingOutcome> direct =
        openFigi.map(
            keys.stream()
                .map(k -> new MappingQuery(IdType.TICKER, k.ticker(), k.compositeCode()))
                .toList());

    Map<Integer, MappingOutcome> viaShareClass = resolveLocalListingsByShareClass(keys, direct);

    List<Resolution> resolutions = new ArrayList<>(keys.size());
    for (int i = 0; i < keys.size(); i++) {
      resolutions.add(
          combine(keys.get(i), outcomeAt(direct, i), viaShareClass.getOrDefault(i, null)));
    }
    return resolutions;
  }

  /** Paso 2: listados fuera de EUA cuyo ticker no apareció en su mercado. */
  private Map<Integer, MappingOutcome> resolveLocalListingsByShareClass(
      List<ListingKey> keys, List<MappingOutcome> direct) {
    List<Integer> candidates = new ArrayList<>();
    for (int i = 0; i < keys.size(); i++) {
      if (!ListingMarkets.US.equals(keys.get(i).compositeCode())
          && outcomeAt(direct, i).status() == MappingStatus.NOT_FOUND) {
        candidates.add(i);
      }
    }
    Map<Integer, MappingOutcome> result = new HashMap<>();
    if (candidates.isEmpty()) {
      return result;
    }

    List<MappingOutcome> usListings =
        openFigi.map(
            candidates.stream()
                .map(i -> new MappingQuery(IdType.TICKER, keys.get(i).ticker(), ListingMarkets.US))
                .toList());

    List<Integer> withShareClass = new ArrayList<>();
    List<MappingQuery> localQueries = new ArrayList<>();
    for (int c = 0; c < candidates.size(); c++) {
      int i = candidates.get(c);
      MappingOutcome us = outcomeAt(usListings, c);
      if (us.status() == MappingStatus.FOUND && !isBlank(us.identity().shareClassFigi())) {
        withShareClass.add(i);
        localQueries.add(
            new MappingQuery(
                IdType.SHARE_CLASS_FIGI,
                us.identity().shareClassFigi(),
                keys.get(i).compositeCode()));
      } else {
        result.put(i, us.status() == MappingStatus.ERROR ? us : MappingOutcome.notFound());
      }
    }
    List<MappingOutcome> local = openFigi.map(localQueries);
    for (int j = 0; j < withShareClass.size(); j++) {
      result.put(withShareClass.get(j), outcomeAt(local, j));
    }
    return result;
  }

  private Resolution combine(ListingKey key, MappingOutcome direct, MappingOutcome viaShareClass) {
    InstrumentIdentity figi = null;
    boolean providerError = direct.status() == MappingStatus.ERROR;
    if (direct.status() == MappingStatus.FOUND) {
      figi = direct.identity();
    } else if (viaShareClass != null) {
      if (viaShareClass.status() == MappingStatus.FOUND) {
        figi = viaShareClass.identity();
      } else if (viaShareClass.status() == MappingStatus.ERROR) {
        providerError = true;
      }
    }

    String compositeFigi = figi == null ? null : figi.compositeFigi();
    String shareClassFigi = figi == null ? null : figi.shareClassFigi();
    String name = figi == null ? null : figi.name();
    String localTicker =
        figi == null || figi.ticker() == null || figi.ticker().equalsIgnoreCase(key.ticker())
            ? null
            : figi.ticker();
    String source = figi == null ? null : SOURCE_OPENFIGI;
    String mic = key.micHint();

    boolean isUs = ListingMarkets.US.equals(key.compositeCode());
    if (isUs && usReference != null && (figi == null || mic == null)) {
      ReferenceOutcome reference = usReference.lookup(key.ticker());
      if (reference.status() == ReferenceStatus.FOUND) {
        if (mic == null && ListingMarkets.compositeCodeOfMic(reference.primaryMic()).isPresent()) {
          mic = reference.primaryMic();
        }
        if (figi == null
            && (!isBlank(reference.compositeFigi()) || !isBlank(reference.shareClassFigi()))) {
          compositeFigi = reference.compositeFigi();
          shareClassFigi = reference.shareClassFigi();
          name = reference.name();
          source = SOURCE_MASSIVE;
        }
      } else if (reference.status() == ReferenceStatus.ERROR && figi == null) {
        providerError = true;
      }
    }
    if (mic == null) {
      mic = ListingMarkets.primaryMic(key.compositeCode()).orElse(null);
    }
    String quoteCurrency =
        ListingMarkets.quoteCurrency(key.compositeCode(), key.currencyHint()).orElse(null);

    Outcome outcome;
    if (!isBlank(compositeFigi) || !isBlank(shareClassFigi)) {
      outcome = Outcome.RESOLVED;
    } else {
      outcome = providerError ? Outcome.ERROR : Outcome.NOT_FOUND;
    }
    return new Resolution(
        outcome,
        compositeFigi,
        shareClassFigi,
        mic,
        quoteCurrency,
        localTicker,
        name,
        outcome == Outcome.RESOLVED ? source : null);
  }

  private static MappingOutcome outcomeAt(List<MappingOutcome> outcomes, int index) {
    if (outcomes == null || index >= outcomes.size() || outcomes.get(index) == null) {
      return MappingOutcome.error();
    }
    return outcomes.get(index);
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
