package com.mx.cryptomonitor.marketdata.domain.model;

/**
 * Testigos del calendario de mercado (ADR-0042 D1/D3). El orden de declaración es la preferencia
 * para el nombre del festivo: primero los nombres en español de fuentes propias u oficiales.
 */
public enum HolidaySource {
  MANUAL(true),
  BMV_OFFICIAL(true),
  SEED(false),
  BMV_RULES(false),
  BANXICO_FIX(true),
  FMP(false),
  API_NINJAS(false),
  FINNHUB(false),
  MASSIVE(false);

  private final boolean assertsSessions;

  HolidaySource(boolean assertsSessions) {
    this.assertsSessions = assertsSessions;
  }

  /**
   * Si la fuente puede afirmar que hubo o habrá sesión. Para las demás, que una fecha no aparezca
   * no prueba nada: pueden tener huecos (FMP antes de 2012-09) o cubrir solo un año (API Ninjas).
   */
  public boolean assertsSessions() {
    return assertsSessions;
  }
}
