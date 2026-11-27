package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.LocalTime;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decide si un día de un mercado tuvo (o tendrá) sesión a partir de todo lo que dijeron las fuentes
 * (ADR-0042 D3). Sin I/O: recibe la evidencia de una fecha y si esa fecha ya pasó.
 *
 * <ol>
 *   <li>R1: un ajuste manual gana siempre.
 *   <li>R2: en un día pasado, si Banxico publicó FIX hubo sesión, diga lo que diga el resto (lo
 *       ocurrido gana sobre lo planeado, incluso sobre el calendario oficial).
 *   <li>R3: el calendario oficial de la bolsa decide cierres y aperturas.
 *   <li>R4: dos fuentes independientes que coinciden en el cierre lo confirman.
 *   <li>R5: un solo testigo de cierre sin contradicción se aplica como provisional.
 *   <li>R6: testigos que no coinciden en el tipo de cierre dejan el día en disputa, sin aplicar.
 * </ol>
 *
 * <p>Solo las fuentes con {@link HolidaySource#assertsSessions()} pueden afirmar que hubo sesión:
 * que una fecha no aparezca en FMP o API Ninjas no es una contradicción.
 */
public final class MarketCalendarReconciler {

  private MarketCalendarReconciler() {}

  public static HolidayResolution resolve(List<HolidayObservation> evidence, boolean pastDay) {
    Optional<HolidayObservation> manual = from(evidence, HolidaySource.MANUAL);
    if (manual.isPresent()) {
      return decided(manual.get(), ResolutionStatus.OVERRIDE, evidence);
    }
    Optional<HolidayObservation> banxico =
        from(evidence, HolidaySource.BANXICO_FIX).filter(o -> pastDay);
    if (banxico.isPresent() && banxico.get().verdict() == HolidayVerdict.OPEN) {
      return decided(banxico.get(), ResolutionStatus.SESSION, evidence);
    }
    Optional<HolidayObservation> official = from(evidence, HolidaySource.BMV_OFFICIAL);
    if (official.isPresent()) {
      return decided(official.get(), ResolutionStatus.CONFIRMED, evidence);
    }
    return byWitnesses(evidence, pastDay);
  }

  private static HolidayResolution byWitnesses(List<HolidayObservation> evidence, boolean pastDay) {
    List<HolidayObservation> closing =
        evidence.stream()
            .filter(o -> o.verdict().closes())
            .filter(o -> pastDay || o.source() != HolidaySource.BANXICO_FIX)
            .toList();
    if (closing.isEmpty()) {
      return new HolidayResolution(
          HolidayVerdict.OPEN, ResolutionStatus.SESSION, null, null, Set.of(), Set.of());
    }
    Set<HolidaySource> witnesses = sourcesOf(closing);
    Set<HolidayVerdict> kinds =
        closing.stream().map(HolidayObservation::verdict).collect(Collectors.toSet());
    if (kinds.size() > 1) {
      return new HolidayResolution(
          HolidayVerdict.CLOSED,
          ResolutionStatus.DISPUTED,
          null,
          preferredName(closing),
          Set.of(),
          witnesses);
    }
    HolidayVerdict verdict = kinds.iterator().next();
    // Medio día: si dos fuentes dan horas distintas, la más temprana es la prudente.
    LocalTime earlyClose =
        verdict == HolidayVerdict.EARLY_CLOSE
            ? closing.stream()
                .map(HolidayObservation::earlyClose)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null)
            : null;
    ResolutionStatus status =
        witnesses.size() >= 2 ? ResolutionStatus.CONFIRMED : ResolutionStatus.PROVISIONAL;
    return new HolidayResolution(
        verdict, status, earlyClose, preferredName(closing), witnesses, Set.of());
  }

  private static HolidayResolution decided(
      HolidayObservation decider, ResolutionStatus whenClosed, List<HolidayObservation> evidence) {
    HolidayVerdict verdict = decider.verdict();
    if (!verdict.closes()) {
      Set<HolidaySource> dissenters =
          sourcesOf(evidence.stream().filter(o -> o.verdict().closes()).toList());
      return new HolidayResolution(
          HolidayVerdict.OPEN,
          whenClosed == ResolutionStatus.OVERRIDE
              ? ResolutionStatus.OVERRIDE
              : ResolutionStatus.SESSION,
          null,
          null,
          EnumSet.of(decider.source()),
          dissenters);
    }
    List<HolidayObservation> agreeing =
        evidence.stream().filter(o -> o.verdict().closes()).toList();
    Set<HolidaySource> dissenters =
        sourcesOf(
            evidence.stream()
                .filter(o -> !o.verdict().closes() && o.source().assertsSessions())
                .toList());
    return new HolidayResolution(
        verdict,
        whenClosed,
        decider.earlyClose(),
        Optional.ofNullable(decider.name()).orElseGet(() -> preferredName(agreeing)),
        sourcesOf(agreeing),
        dissenters);
  }

  private static Optional<HolidayObservation> from(
      List<HolidayObservation> evidence, HolidaySource source) {
    return evidence.stream().filter(o -> o.source() == source).findFirst();
  }

  private static Set<HolidaySource> sourcesOf(List<HolidayObservation> observations) {
    Set<HolidaySource> sources = EnumSet.noneOf(HolidaySource.class);
    observations.forEach(o -> sources.add(o.source()));
    return sources;
  }

  private static String preferredName(List<HolidayObservation> observations) {
    return observations.stream()
        .filter(o -> o.name() != null && !o.name().isBlank())
        .min(Comparator.comparing(HolidayObservation::source))
        .map(HolidayObservation::name)
        .orElse(null);
  }
}
