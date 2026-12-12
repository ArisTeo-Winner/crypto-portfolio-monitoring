package com.mx.cryptomonitor.portfolio.application.port.in;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;

public interface PortfolioQueryPort {

  List<PortfolioEntry> getPortfolioEntriesByUser(UUID userId);

  default List<PortfolioEntry> getPortfolioEntriesByPortfolios(
      UUID userId, Collection<UUID> portfolioIds) {
    return getPortfolioEntriesByUser(userId);
  }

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

  default List<PortfolioEntry> getPortfolioEntriesByPortfoliosAndSymbol(
      UUID userId, Collection<UUID> portfolioIds, String assetSymbol) {
    return getPortfolioEntryByUserAndSymbol(userId, assetSymbol).stream().toList();
  }

  Optional<UUID> getPortfolioEntryIdByUserAndSymbol(UUID userId, String assetSymbol);

  default Optional<UUID> getPortfolioEntryIdByUserAndSymbol(
      UUID userId, String assetSymbol, String currency) {
    return getPortfolioEntryIdByUserAndSymbol(userId, assetSymbol);
  }

  default Optional<UUID> getPortfolioEntryIdByPortfolioAndSymbol(
      UUID userId, UUID portfolioId, String assetSymbol, String currency) {
    return getPortfolioEntryIdByUserAndSymbol(userId, assetSymbol, currency);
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

  default PortfolioHoldingsPerformanceResponse getHoldingsPerformanceByScope(
      UUID userId, PortfolioScope scope, String period, String baseCurrency) {
    return getHoldingsPerformanceByPortfolioId(
        userId, scope == null ? "overview" : scope.headerValue(), period, baseCurrency);
  }

  default boolean isLegacyAssetTypeScope(String rawScope) {
    return false;
  }

  default boolean isLegacyOverviewAlias(String rawScope) {
    return false;
  }

  Optional<BigDecimal> getCurrentCryptoPrice(String assetSymbol);

  LocalDateTime now();
}
