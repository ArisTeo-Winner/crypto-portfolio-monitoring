package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceBarEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageEntity;
import com.mx.cryptomonitor.portfolio.domain.model.DailyPriceCoverageId;
import com.mx.cryptomonitor.portfolio.domain.repository.DailyPriceBarRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.DailyPriceCoverageRepository;

import lombok.RequiredArgsConstructor;

/**
 * Guarda los cierres descargados y extiende la cobertura en la misma transacción (ADR-0034 D5): si
 * algo falla, la cobertura no cambia.
 */
@Service
@RequiredArgsConstructor
public class DailyPriceStoreWriter {

  /** Cierre crudo con el proveedor que lo entregó: un tramo puede llenarse entre varios. */
  public record SourcedClose(LocalDate date, BigDecimal close, String provider) {}

  /**
   * Hasta dónde llegó la cadena al pedir el inicio de un tramo (ADR-0034 D6 rev. 3). Solo cuenta
   * para la primera descarga y para los tramos hacia atrás; la cola sigue D13.
   */
  public enum HeadOutcome {
    /** Algún proveedor llegó al inicio pedido. */
    REACHED,
    /** Todos respondieron y ninguno llega tan atrás: no hay datos antes de la primera barra. */
    EXHAUSTED,
    /** Ninguno llegó y al menos uno falló: el inicio queda pendiente y se reintenta. */
    INCOMPLETE
  }

  private final DailyPriceBarRepository bars;
  private final DailyPriceCoverageRepository coverages;
  private final Clock clock;

  /**
   * @param closes cierres crudos de {@code [from, to]}, ya filtrados
   * @param backward el tramo es anterior a la cobertura
   * @param head hasta dónde llegó la cadena en el inicio del tramo
   */
  @Transactional
  public void save(
      PriceListing listing,
      List<SourcedClose> closes,
      LocalDate from,
      LocalDate to,
      boolean backward,
      HeadOutcome head) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    Set<LocalDate> stored =
        bars
            .findByMarketAndSymbolAndBarDateBetweenOrderByBarDateAsc(
                listing.market(), listing.symbol(), from, to)
            .stream()
            .map(DailyPriceBarEntity::getBarDate)
            .collect(Collectors.toSet());
    bars.saveAll(
        closes.stream()
            .filter(c -> !stored.contains(c.date()))
            .map(
                c ->
                    DailyPriceBarEntity.builder()
                        .market(listing.market())
                        .symbol(listing.symbol())
                        .barDate(c.date())
                        .close(c.close())
                        .currency(listing.currency())
                        .provider(c.provider())
                        .fetchedAt(now)
                        .build())
            .toList());

    Optional<LocalDate> firstBar =
        closes.stream().map(SourcedClose::date).min(Comparator.naturalOrder());
    Optional<LocalDate> lastBar =
        closes.stream().map(SourcedClose::date).max(Comparator.naturalOrder());
    Optional<DailyPriceCoverageEntity> current =
        coverages.findById(new DailyPriceCoverageId(listing.market(), listing.symbol()));
    if (current.isEmpty()) {
      // Sin nada recibido no se sabe hasta dónde llega la cadena: se vuelve a preguntar.
      if (lastBar.isEmpty()) {
        return;
      }
      DailyPriceCoverageEntity created =
          DailyPriceCoverageEntity.builder()
              .market(listing.market())
              .symbol(listing.symbol())
              .coveredFrom(firstBar.get())
              .coveredTo(lastBar.get())
              .updatedAt(now)
              .build();
      applyHead(created, head, from, firstBar, now);
      coverages.save(created);
      return;
    }
    DailyPriceCoverageEntity coverage = current.get();
    if (backward) {
      applyHead(coverage, head, from, firstBar, now);
    } else if (lastBar.isPresent() && lastBar.get().isAfter(coverage.getCoveredTo())) {
      // D13: la cola avanza solo con cierres recibidos.
      coverage.setCoveredTo(lastBar.get());
    } else {
      return;
    }
    coverage.setUpdatedAt(now);
    coverages.save(coverage);
  }

  /**
   * D6 rev. 3: la cobertura llega al inicio pedido solo si un proveedor lo alcanzó. Si no, empieza
   * en la primera barra real y lo anterior queda como tramo pendiente, que se vuelve a pedir según
   * {@code headCheckedAt}.
   */
  private static void applyHead(
      DailyPriceCoverageEntity coverage,
      HeadOutcome head,
      LocalDate from,
      Optional<LocalDate> firstBar,
      OffsetDateTime now) {
    if (head == HeadOutcome.REACHED) {
      if (from.isBefore(coverage.getCoveredFrom())) {
        coverage.setCoveredFrom(from);
      }
      coverage.setHistoryFloor(null);
      coverage.setHeadCheckedAt(null);
      return;
    }
    firstBar
        .filter(first -> first.isBefore(coverage.getCoveredFrom()))
        .ifPresent(coverage::setCoveredFrom);
    coverage.setHistoryFloor(head == HeadOutcome.EXHAUSTED ? coverage.getCoveredFrom() : null);
    coverage.setHeadCheckedAt(now);
  }
}
