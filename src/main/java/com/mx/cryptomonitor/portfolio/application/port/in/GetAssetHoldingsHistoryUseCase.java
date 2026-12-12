package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.UUID;

import com.mx.cryptomonitor.portfolio.application.dto.response.AssetHoldingsHistoryResponse;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;

public interface GetAssetHoldingsHistoryUseCase {

  /**
   * @param baseCurrency moneda base del usuario (USD | MXN): la serie y los precios de las
   *     operaciones se convierten con el FIX de cada día (ADR-0044 F3); null = en la moneda del
   *     listado, como antes
   */
  AssetHoldingsHistoryResponse getAssetHoldingsHistory(
      UUID userId, String symbol, String range, String baseCurrency);

  default AssetHoldingsHistoryResponse getAssetHoldingsHistory(
      UUID userId, PortfolioScope scope, String symbol, String range, String baseCurrency) {
    return getAssetHoldingsHistory(userId, symbol, range, baseCurrency);
  }

  /** En la moneda del listado (formato legado). */
  default AssetHoldingsHistoryResponse getAssetHoldingsHistory(
      UUID userId, String symbol, String range) {
    return getAssetHoldingsHistory(userId, symbol, range, null);
  }
}
