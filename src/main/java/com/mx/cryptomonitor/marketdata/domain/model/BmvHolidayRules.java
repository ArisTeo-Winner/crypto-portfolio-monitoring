package com.mx.cryptomonitor.marketdata.domain.model;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.TemporalAdjusters;
import java.util.Map;
import java.util.TreeMap;

/**
 * Días sin operación de la BMV (y del SIC) por año (ADR-0040 F4). La BMV opera en días hábiles
 * bancarios, así que sigue el calendario de días inhábiles de la CNBV: los feriados de ley (LFT
 * art. 74) más Jueves y Viernes Santo, el 2 de noviembre y el 12 de diciembre. Un feriado en fin de
 * semana no se recorre.
 *
 * <p>Verificado contra los días hábiles sin FIX de Banxico 2023–2026 y contra los días sin
 * operación de una emisora de la BMV en EODHD (2025-12-12 y 2026-11-02 sin operación).
 */
public final class BmvHolidayRules {

  // La transmisión del Poder Ejecutivo es cada seis años: 1 de octubre de 2024, 2030, 2036…
  private static final int FIRST_TRANSMISSION_YEAR = 2024;

  private BmvHolidayRules() {}

  /** Fechas entre semana sin operación, con su nombre, en orden. */
  public static Map<LocalDate, String> holidays(int year) {
    Map<LocalDate, String> days = new TreeMap<>();
    add(days, LocalDate.of(year, Month.JANUARY, 1), "Ano Nuevo");
    add(days, nthMonday(year, Month.FEBRUARY, 1), "Dia de la Constitucion");
    add(days, nthMonday(year, Month.MARCH, 3), "Natalicio de Benito Juarez");
    LocalDate easter = easterSunday(year);
    add(days, easter.minusDays(3), "Jueves Santo");
    add(days, easter.minusDays(2), "Viernes Santo");
    add(days, LocalDate.of(year, Month.MAY, 1), "Dia del Trabajo");
    add(days, LocalDate.of(year, Month.SEPTEMBER, 16), "Dia de la Independencia");
    if (year >= FIRST_TRANSMISSION_YEAR && (year - FIRST_TRANSMISSION_YEAR) % 6 == 0) {
      add(days, LocalDate.of(year, Month.OCTOBER, 1), "Transmision del Poder Ejecutivo Federal");
    }
    add(days, LocalDate.of(year, Month.NOVEMBER, 2), "Dia de Muertos");
    add(days, nthMonday(year, Month.NOVEMBER, 3), "Dia de la Revolucion");
    add(days, LocalDate.of(year, Month.DECEMBER, 12), "Dia de la Virgen de Guadalupe");
    add(days, LocalDate.of(year, Month.DECEMBER, 25), "Navidad");
    return days;
  }

  private static void add(Map<LocalDate, String> days, LocalDate date, String name) {
    DayOfWeek day = date.getDayOfWeek();
    if (day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY) {
      days.put(date, name);
    }
  }

  private static LocalDate nthMonday(int year, Month month, int n) {
    return LocalDate.of(year, month, 1)
        .with(TemporalAdjusters.dayOfWeekInMonth(n, DayOfWeek.MONDAY));
  }

  /** Domingo de Pascua (algoritmo gregoriano anónimo de Meeus/Jones/Butcher). */
  static LocalDate easterSunday(int year) {
    int a = year % 19;
    int b = year / 100;
    int c = year % 100;
    int d = b / 4;
    int e = b % 4;
    int f = (b + 8) / 25;
    int g = (b - f + 1) / 3;
    int h = (19 * a + b - d - g + 15) % 30;
    int i = c / 4;
    int k = c % 4;
    int l = (32 + 2 * e + 2 * i - h - k) % 7;
    int m = (a + 11 * h + 22 * l) / 451;
    int month = (h + l - 7 * m + 114) / 31;
    int day = ((h + l - 7 * m + 114) % 31) + 1;
    return LocalDate.of(year, month, day);
  }
}
