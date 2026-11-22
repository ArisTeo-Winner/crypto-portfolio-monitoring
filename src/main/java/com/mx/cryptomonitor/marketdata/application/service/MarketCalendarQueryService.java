package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarQueryPort;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketStatusSnapshot;

/** Sesión de mercado por listado (ADR-0040 F4) sobre el calendario de ADR-0012. */
@Service
public class MarketCalendarQueryService implements MarketCalendarQueryPort {

  private final TradingCalendarService calendar;
  private final Clock clock;

  public MarketCalendarQueryService(TradingCalendarService calendar, Clock clock) {
    this.calendar = calendar;
    this.clock = clock;
  }

  @Override
  public Optional<MarketSession> sessionFor(String mic, String quoteCurrency) {
    Market market = Market.fromMic(mic);
    if (market == null && mic == null) {
      market = Market.fromCurrencyAndExchange(quoteCurrency, null);
    }
    if (market == null) {
      return Optional.empty();
    }
    MarketStatusSnapshot status = calendar.statusAt(market, clock.instant());
    return Optional.of(
        new MarketSession(
            market.code(),
            status.phase().name(),
            status.reasonCode() == null ? null : status.reasonCode().name(),
            status.isOpen(),
            status.nextChangeAt(),
            status.nextChangeType() == null ? null : status.nextChangeType().name()));
  }
}
