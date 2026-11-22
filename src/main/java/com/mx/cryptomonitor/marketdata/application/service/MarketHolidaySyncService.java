package com.mx.cryptomonitor.marketdata.application.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.marketdata.application.port.out.MarketHolidayData;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketHolidayProviderPort;
import com.mx.cryptomonitor.marketdata.domain.model.BmvHolidayRules;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Ingesta del calendario US a {@code market_holiday} (ADR-0012, F4). Prueba los proveedores en
 * orden ({@code @Order}: Massive primario → Finnhub fallback) y usa el primero que devuelva datos;
 * inserta solo las fechas faltantes (preserva el seed verificado). Opt-in vía {@code
 * marketdata.holiday-sync.enabled}. La BMV no tiene proveedor: su calendario se genera por reglas
 * ({@link BmvHolidayRules}, ADR-0040 F4).
 */
@Service
@Slf4j
public class MarketHolidaySyncService {

  private static final int NAME_MAX = 80;

  private final List<MarketHolidayProviderPort> providers;
  private final MarketHolidayRepository repository;
  private final boolean enabled;
  private final boolean mxEnabled;
  private final Clock clock;

  public MarketHolidaySyncService(
      List<MarketHolidayProviderPort> providers,
      MarketHolidayRepository repository,
      boolean enabled) {
    this(providers, repository, enabled, false, Clock.systemUTC());
  }

  /**
   * @param mxEnabled genera el calendario de la BMV por reglas (ADR-0040 F4); no usa la red
   */
  @Autowired
  public MarketHolidaySyncService(
      List<MarketHolidayProviderPort> providers,
      MarketHolidayRepository repository,
      @Value("${marketdata.holiday-sync.enabled:false}") boolean enabled,
      @Value("${marketdata.holiday-sync.mx.enabled:true}") boolean mxEnabled,
      Clock clock) {
    this.providers = providers;
    this.repository = repository;
    this.enabled = enabled;
    this.mxEnabled = mxEnabled;
    this.clock = clock;
  }

  @Scheduled(cron = "${marketdata.holiday-sync.cron:0 0 3 1 * *}")
  public void scheduledSync() {
    if (mxEnabled) {
      try {
        syncMxHolidays();
      } catch (RuntimeException ex) {
        log.warn("Generacion del calendario BMV fallo; se usara lo sembrado", ex);
      }
    }
    if (!enabled) {
      return;
    }
    try {
      syncUsHolidays();
    } catch (RuntimeException ex) {
      log.warn("Sincronización del calendario US falló; se usará lo sembrado", ex);
    }
  }

  /**
   * Al arrancar, para que el calendario de la BMV nunca se quede sin el año en curso ni el
   * siguiente (el seed solo trae años fijos).
   */
  @EventListener(ApplicationReadyEvent.class)
  public void onStartup() {
    if (!mxEnabled) {
      return;
    }
    try {
      syncMxHolidays();
    } catch (RuntimeException ex) {
      log.warn("Generacion del calendario BMV al arrancar fallo; se usara lo sembrado", ex);
    }
  }

  /**
   * Inserta los días sin operación de la BMV del año en curso y del siguiente que falten (ADR-0040
   * F4). Las fechas ya existentes (seed o carga manual) no se tocan.
   */
  public int syncMxHolidays() {
    int year = LocalDate.now(clock.withZone(Market.MX_BMV.zone())).getYear();
    Set<LocalDate> existing =
        repository.findByMarket(Market.MX_BMV.name()).stream()
            .map(MarketHolidayEntity::getHolidayDate)
            .collect(Collectors.toSet());
    List<MarketHolidayEntity> toSave = new ArrayList<>();
    for (int y = year; y <= year + 1; y++) {
      BmvHolidayRules.holidays(y)
          .forEach(
              (date, name) -> {
                if (!existing.contains(date)) {
                  toSave.add(
                      MarketHolidayEntity.builder()
                          .market(Market.MX_BMV.name())
                          .holidayDate(date)
                          .name(truncate(name))
                          .earlyClose(null)
                          .build());
                }
              });
    }
    if (toSave.isEmpty()) {
      return 0;
    }
    try {
      repository.saveAll(toSave);
    } catch (DataIntegrityViolationException ex) {
      // Otra instancia insertó las mismas fechas (unique market+holiday_date); benigno.
      log.debug("Calendario BMV ya insertado por otra instancia", ex);
      return 0;
    }
    log.info("Calendario BMV: {} fechas nuevas generadas por reglas.", toSave.size());
    return toSave.size();
  }

  /** Ingesta el calendario US con fallback; retorna cuántas fechas nuevas insertó. */
  public int syncUsHolidays() {
    List<MarketHolidayData> fetched = fetchWithFallback();
    if (fetched.isEmpty()) {
      log.info("Calendario US: ningún proveedor devolvió datos; se conserva el seed.");
      return 0;
    }
    Set<LocalDate> existing =
        repository.findByMarket(Market.US_EQUITY.name()).stream()
            .map(MarketHolidayEntity::getHolidayDate)
            .collect(Collectors.toSet());
    List<MarketHolidayEntity> toSave =
        fetched.stream()
            .filter(h -> h.market() == Market.US_EQUITY && h.date() != null)
            .filter(h -> !existing.contains(h.date()))
            .map(
                h ->
                    MarketHolidayEntity.builder()
                        .market(Market.US_EQUITY.name())
                        .holidayDate(h.date())
                        .name(truncate(h.name()))
                        .earlyClose(h.earlyClose())
                        .build())
            .toList();
    if (toSave.isEmpty()) {
      return 0;
    }
    repository.saveAll(toSave);
    log.info("Calendario US: {} fechas nuevas insertadas.", toSave.size());
    return toSave.size();
  }

  private List<MarketHolidayData> fetchWithFallback() {
    for (MarketHolidayProviderPort provider : providers) {
      try {
        List<MarketHolidayData> data = provider.fetchHolidays();
        if (!data.isEmpty()) {
          log.info(
              "Calendario US obtenido de {} ({} filas).", provider.providerName(), data.size());
          return data;
        }
      } catch (RuntimeException ex) {
        log.warn("Proveedor {} falló; se intenta el siguiente.", provider.providerName(), ex);
      }
    }
    return List.of();
  }

  private String truncate(String name) {
    String value = name == null ? "Holiday" : name;
    return value.length() > NAME_MAX ? value.substring(0, NAME_MAX) : value;
  }
}
