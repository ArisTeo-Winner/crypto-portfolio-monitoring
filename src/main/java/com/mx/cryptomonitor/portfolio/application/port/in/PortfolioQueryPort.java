package com.mx.cryptomonitor.portfolio.application.port.in;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;

public interface PortfolioQueryPort {

  List<PortfolioEntry> getPortfolioEntriesByUser(UUID userId);

  /** Con el símbolo en dos monedas (ADR-0032 D2), la posición en dólares. */
  Optional<PortfolioEntry> getPortfolioEntryByUserAndSymbol(UUID userId, String assetSymbol);

  /**
   * @param currency moneda de la posición; null = como {@link
   *     #getPortfolioEntryByUserAndSymbol(UUID, String)}
   */
  default Optional<PortfolioEntry> getPortfolioEntryByUserAndSymbol(
      UUID userId, String assetSymbol, String currency) {
    return getPortfolioEntryByUserAndSymbol(userId, assetSymbol);
  }

  Optional<UUID> getPortfolioEntryIdByUserAndSymbol(UUID userId, String assetSymbol);

  default Optional<UUID> getPortfolioEntryIdByUserAndSymbol(
      UUID userId, String assetSymbol, String currency) {
    return getPortfolioEntryIdByUserAndSymbol(userId, assetSymbol);
  }

  /** Importes en dólares. */
  PortfolioHoldingsPerformanceResponse getHoldingsPerformanceByPortfolioId(
      UUID userId, String portfolioId, String period);

  /**
   * @param baseCurrency moneda en que se suman las posiciones (ADR-0032 D5)
   */
  default PortfolioHoldingsPerformanceResponse getHoldingsPerformanceByPortfolioId(
      UUID userId, String portfolioId, String period, String baseCurrency) {
    return getHoldingsPerformanceByPortfolioId(userId, portfolioId, period);
  }

  Optional<BigDecimal> getCurrentCryptoPrice(String assetSymbol);

  LocalDateTime now();
}
