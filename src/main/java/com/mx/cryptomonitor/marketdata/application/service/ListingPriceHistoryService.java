package com.mx.cryptomonitor.marketdata.application.service;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.BmvMarketDataPort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingPriceHistoryPort;
import com.mx.cryptomonitor.marketdata.domain.model.BmvHistoricalPoint;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Histórico de la BMV desde DataBursatil. No guarda nada: el almacén de cierres diarios de {@code
 * portfolio} (ADR-0034) decide qué pedir y lo conserva.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ListingPriceHistoryService implements ListingPriceHistoryPort {

  private static final String XMEX = "XMEX";

  private final BmvMarketDataPort databursatil;

  @Override
  public Optional<List<ListingClose>> dailyCloses(
      String symbol, String mic, LocalDate from, LocalDate to) {
    if (!XMEX.equalsIgnoreCase(mic) || symbol == null || symbol.isBlank()) {
      return Optional.empty();
    }
    for (String emisoraSerie : candidates(symbol.trim().toUpperCase(Locale.ROOT))) {
      try {
        Map<LocalDate, BmvHistoricalPoint> points =
            databursatil.getHistory(emisoraSerie, from, to).block();
        return Optional.of(
            points == null
                ? List.of()
                : points.values().stream()
                    .filter(p -> p.closePrice() != null && p.closePrice().signum() > 0)
                    .sorted(Comparator.comparing(BmvHistoricalPoint::date))
                    .map(p -> new ListingClose(p.date(), p.closePrice()))
                    .toList());
      } catch (RuntimeException ex) {
        log.debug(
            "DataBursatil sin histórico para {}: {}", emisoraSerie, ex.getClass().getSimpleName());
      }
    }
    return Optional.empty();
  }

  // En DataBursatil un valor del SIC lleva asterisco (NVDA*; NVDA solo responde 400) y una emisora
  // local no (BIMBOA, MELIN).
  private static List<String> candidates(String ticker) {
    return ticker.endsWith("*") ? List.of(ticker) : List.of(ticker, ticker + "*");
  }
}
