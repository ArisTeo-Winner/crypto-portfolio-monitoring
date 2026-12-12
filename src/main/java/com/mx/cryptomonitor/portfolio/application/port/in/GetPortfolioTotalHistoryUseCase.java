package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.UUID;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioHistoryResult;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;

public interface GetPortfolioTotalHistoryUseCase {

  /** En dólares, la moneda base por defecto. */
  default PortfolioHistoryResult getTotalHistory(UUID userId, String range, String assetTypes) {
    return getTotalHistory(userId, range, assetTypes, "USD");
  }

  /**
   * Serie y métricas calculadas en {@code baseCurrency} desde el principio (ADR-0044): cada
   * operación se lleva a la base con el tipo de cambio de su fecha y cada precio con el de su día;
   * lo que ya está en la base no se convierte.
   *
   * @param baseCurrency {@code USD} o {@code MXN}
   */
  PortfolioHistoryResult getTotalHistory(
      UUID userId, String range, String assetTypes, String baseCurrency);

  default PortfolioHistoryResult getTotalHistory(
      UUID userId, PortfolioScope scope, String range, String assetTypes, String baseCurrency) {
    return getTotalHistory(userId, range, assetTypes, baseCurrency);
  }
}
