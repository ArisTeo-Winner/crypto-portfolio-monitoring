package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.LocalTime;
import java.util.Set;

/**
 * Decisión sobre un día (ADR-0042 D3).
 *
 * @param sources fuentes que sostienen la decisión (se guardan en {@code market_holiday.sources})
 * @param dissenters fuentes que dijeron otra cosa: con decisión, es una disputa registrada para
 *     revisión; con {@link ResolutionStatus#DISPUTED}, la razón de no aplicar nada
 */
public record HolidayResolution(
    HolidayVerdict verdict,
    ResolutionStatus status,
    LocalTime earlyClose,
    String name,
    Set<HolidaySource> sources,
    Set<HolidaySource> dissenters) {

  public HolidayResolution {
    sources = Set.copyOf(sources);
    dissenters = Set.copyOf(dissenters);
  }

  /** Si el día entra a {@code market_holiday}: un cierre (total o medio día) que sí se aplica. */
  public boolean applies() {
    return verdict.closes() && status != ResolutionStatus.DISPUTED;
  }

  public boolean hasDissent() {
    return !dissenters.isEmpty();
  }
}
