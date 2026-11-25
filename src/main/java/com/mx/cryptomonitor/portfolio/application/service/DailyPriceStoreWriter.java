package com.mx.cryptomonitor.portfolio.application.service;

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

import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider.DailyClose;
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

  private final DailyPriceBarRepository bars;
  private final DailyPriceCoverageRepository coverages;
  private final Clock clock;

  /**
   * @param closes cierres crudos de {@code [from, to]}, ya filtrados
   * @param backward el tramo es anterior a la cobertura (D6: avanza aunque no llegue nada)
   */
  @Transactional
  public void save(
      PriceListing listing,
      String provider,
      List<DailyClose> closes,
      LocalDate from,
      LocalDate to,
      boolean backward) {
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
                        .provider(provider)
                        .fetchedAt(now)
                        .build())
            .toList());

    Optional<LocalDate> lastBar =
        closes.stream().map(DailyClose::date).max(Comparator.naturalOrder());
    Optional<DailyPriceCoverageEntity> current =
        coverages.findById(new DailyPriceCoverageId(listing.market(), listing.symbol()));
    if (current.isEmpty()) {
      // Sin nada recibido no se sabe hasta dónde llega el proveedor: se vuelve a preguntar.
      lastBar.ifPresent(
          last ->
              coverages.save(
                  DailyPriceCoverageEntity.builder()
                      .market(listing.market())
                      .symbol(listing.symbol())
                      .coveredFrom(from)
                      .coveredTo(last)
                      .updatedAt(now)
                      .build()));
      return;
    }
    DailyPriceCoverageEntity coverage = current.get();
    if (backward) {
      if (from.isBefore(coverage.getCoveredFrom())) {
        coverage.setCoveredFrom(from);
      }
    } else if (lastBar.isPresent() && lastBar.get().isAfter(coverage.getCoveredTo())) {
      // D13: la cola avanza solo con cierres recibidos.
      coverage.setCoveredTo(lastBar.get());
    } else {
      return;
    }
    coverage.setUpdatedAt(now);
    coverages.save(coverage);
  }
}
