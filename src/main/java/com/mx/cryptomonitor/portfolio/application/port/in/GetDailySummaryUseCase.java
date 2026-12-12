package com.mx.cryptomonitor.portfolio.application.port.in;

import java.time.LocalDate;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;

/** Resumen del día del portafolio (ADR-0046). */
public interface GetDailySummaryUseCase {

  /**
   * @param date día a resumir; null = la sesión en curso o la última terminada de cada mercado
   * @param displayCurrency moneda base pedida; sin tipo de cambio de hoy se calcula en USD
   */
  DailySummaryResponse getDailySummary(
      UUID userId, LocalDate date, PresentationCurrency displayCurrency);

  default DailySummaryResponse getDailySummary(
      UUID userId, PortfolioScope scope, LocalDate date, PresentationCurrency displayCurrency) {
    return getDailySummary(userId, date, displayCurrency);
  }
}
