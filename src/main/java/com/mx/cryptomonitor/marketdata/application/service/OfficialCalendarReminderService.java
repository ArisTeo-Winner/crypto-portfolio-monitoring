package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.Month;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarStatus;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarPublicationRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Recordatorio de diciembre (ADR-0043 D7): la BMV publica el calendario del año siguiente a fin de
 * año. Si en diciembre todavía no hay publicación vigente, se avisa en el log y en la métrica
 * {@code marketdata.calendar.official.missing}. El sistema sigue funcionando con las fuentes
 * automáticas mientras tanto.
 */
@Service
@Slf4j
public class OfficialCalendarReminderService {

  private final MarketCalendarPublicationRepository publications;
  private final MarketCalendarMetrics metrics;
  private final Clock clock;
  private final boolean enabled;

  public OfficialCalendarReminderService(
      MarketCalendarPublicationRepository publications,
      MarketCalendarMetrics metrics,
      Clock clock,
      @Value("${marketdata.calendar.ingestion.enabled:true}") boolean enabled) {
    this.publications = publications;
    this.metrics = metrics;
    this.clock = clock;
    this.enabled = enabled;
  }

  @EventListener(ApplicationReadyEvent.class)
  @Scheduled(
      cron = "${marketdata.calendar.official-reminder.cron:0 0 9 * * *}",
      zone = "America/Mexico_City")
  public void check() {
    if (!enabled) {
      return;
    }
    Market market = Market.MX_BMV;
    LocalDate today = LocalDate.now(clock.withZone(market.zone()));
    int nextYear = today.getYear() + 1;
    boolean missing =
        today.getMonth() == Month.DECEMBER
            && !publications.existsByMarketAndCalendarYearAndStatus(
                market.name(), (short) nextYear, OfficialCalendarStatus.PUBLISHED);
    metrics.officialMissing(market, nextYear, missing);
    if (missing) {
      log.warn(
          "Falta publicar el calendario oficial {} {}: cárgalo desde el portal de la bolsa"
              + " (POST /api/v1/admin/market-calendars/{}/years/{}/publications)",
          market,
          nextYear,
          market,
          nextYear);
    }
  }
}
