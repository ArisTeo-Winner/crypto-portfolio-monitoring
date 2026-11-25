package com.mx.cryptomonitor.portfolio.infrastructure.outbound.marketdata;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.ListingPriceHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingPriceHistoryPort.ListingClose;
import com.mx.cryptomonitor.portfolio.application.port.out.DailyCloseProvider;
import com.mx.cryptomonitor.portfolio.domain.exception.MarketDataServerException;
import com.mx.cryptomonitor.portfolio.domain.exception.UnknownAssetSymbolException;

/**
 * Cierres de la BMV en pesos desde DataBursatil (ADR-0034 R2), primero para {@code MX}. El precio
 * viene ajustado por splits (verificado con NVDA* en jun-2024); el almacén lo guarda crudo.
 */
@Component
@Order(1)
public class DataBursatilDailyCloseProvider implements DailyCloseProvider {

  private static final String XMEX = "XMEX";

  private final ListingPriceHistoryPort listingPriceHistory;

  public DataBursatilDailyCloseProvider(ListingPriceHistoryPort listingPriceHistory) {
    this.listingPriceHistory = listingPriceHistory;
  }

  @Override
  public String name() {
    return "DATABURSATIL";
  }

  @Override
  public boolean supports(String market) {
    return "MX".equals(market);
  }

  @Override
  public boolean splitAdjusted(String market) {
    return true;
  }

  @Override
  public List<DailyClose> fetchDailyCloses(
      String market, String symbol, LocalDate from, LocalDate to) {
    Optional<List<ListingClose>> closes;
    try {
      closes = listingPriceHistory.dailyCloses(symbol, XMEX, from, to);
    } catch (RuntimeException ex) {
      throw new MarketDataServerException("DataBursatil no disponible para " + symbol);
    }
    return closes
        .orElseThrow(() -> new UnknownAssetSymbolException("DataBursatil no conoce " + symbol))
        .stream()
        .map(c -> new DailyClose(c.date(), c.close()))
        .toList();
  }
}
