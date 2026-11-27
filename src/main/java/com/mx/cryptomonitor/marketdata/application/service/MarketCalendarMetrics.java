package com.mx.cryptomonitor.marketdata.application.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Métricas del calendario de mercado (ADR-0042 D8, ADR-0043 D7). Sin datos sensibles en etiquetas:
 * solo mercado, fuente, resultado y año.
 */
@Component
public class MarketCalendarMetrics {

  /** Resultado de preguntar a una fuente. */
  public enum FetchOutcome {
    OK,
    EMPTY,
    ERROR,
    UNAUTHORIZED
  }

  private final MeterRegistry registry;
  private final Map<String, AtomicLong> gauges = new ConcurrentHashMap<>();

  public MarketCalendarMetrics(MeterRegistry registry) {
    this.registry = registry;
  }

  public void sourceFetched(Market market, HolidaySource source, FetchOutcome outcome) {
    registry
        .counter(
            "marketdata.calendar.source.fetch",
            "market",
            market.name(),
            "source",
            source.name(),
            "outcome",
            outcome.name().toLowerCase(java.util.Locale.ROOT))
        .increment();
  }

  public void disputes(Market market, int count) {
    if (count > 0) {
      registry.counter("marketdata.calendar.disputes", "market", market.name()).increment(count);
    }
  }

  public void provisional(Market market, long count) {
    gauge("marketdata.calendar.provisional", market, null, count);
  }

  public void coverageUntil(Market market, int year) {
    gauge("marketdata.calendar.coverage.until", market, null, year);
  }

  public void officialMissing(Market market, int year, boolean missing) {
    gauge("marketdata.calendar.official.missing", market, year, missing ? 1 : 0);
  }

  public void publicationPublished(Market market) {
    registry
        .counter("marketdata.calendar.publication.published", "market", market.name())
        .increment();
  }

  public void activeOverrides(long count) {
    gauges
        .computeIfAbsent(
            "marketdata.calendar.override.active",
            name -> {
              AtomicLong value = new AtomicLong();
              Gauge.builder(name, value, AtomicLong::get).register(registry);
              return value;
            })
        .set(count);
  }

  private void gauge(String name, Market market, Integer year, long value) {
    String key = name + "|" + market + "|" + year;
    gauges
        .computeIfAbsent(
            key,
            k -> {
              AtomicLong holder = new AtomicLong();
              Gauge.Builder<AtomicLong> builder =
                  Gauge.builder(name, holder, AtomicLong::get).tag("market", market.name());
              if (year != null) {
                builder.tag("year", String.valueOf(year));
              }
              builder.register(registry);
              return holder;
            })
        .set(value);
  }
}
