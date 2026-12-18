package com.mx.cryptomonitor.portfolio.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;

public interface PortfolioEntryRepository extends JpaRepository<PortfolioEntry, UUID> {

  List<PortfolioEntry> findByUserId(UUID userId);

  List<PortfolioEntry> findByPortfolioId(UUID portfolioId);

  List<PortfolioEntry> findByPortfolioIdIn(Collection<UUID> portfolioIds);

  List<PortfolioEntry> findByPortfolioIdAndAssetSymbol(UUID portfolioId, String assetSymbol);

  Optional<PortfolioEntry> findByPortfolioIdAndAssetSymbolAndPositionCurrency(
      UUID portfolioId, String assetSymbol, String positionCurrency);

  long countByPortfolioId(UUID portfolioId);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("DELETE FROM PortfolioEntry p WHERE p.portfolioId = :portfolioId")
  int deleteByPortfolioId(@Param("portfolioId") UUID portfolioId);

  /** Una por moneda (ADR-0032 D2): NVDA en pesos y NVDA en dólares son dos posiciones. */
  List<PortfolioEntry> findByUserIdAndAssetSymbol(UUID userId, String assetSymbol);

  Optional<PortfolioEntry> findByUserIdAndAssetSymbolAndPositionCurrency(
      UUID userId, String assetSymbol, String positionCurrency);

  // Nuevo mÃ©todo para obtener sÃ­mbolos de activos Ãºnicos
  @Query("SELECT DISTINCT p.assetSymbol FROM PortfolioEntry p")
  List<String> findDistinctAssetSymbols();

  @Query("SELECT DISTINCT p.userId FROM PortfolioEntry p")
  List<UUID> findDistinctUserIds();

  // Nuevo mÃ©todo para obtener entradas por sÃ­mbolo de activo
  @Query("SELECT p FROM PortfolioEntry p WHERE p.assetSymbol = :symbol")
  List<PortfolioEntry> findByAssetSymbol(@Param("symbol") String symbol);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "UPDATE PortfolioEntry p SET p.shareClassFigi = :shareClassFigi,"
          + " p.compositeFigi = :compositeFigi, p.mic = :mic, p.quoteCurrency = :quoteCurrency"
          + " WHERE p.portfolioEntryId = :id")
  int updateListingIdentity(
      @Param("id") UUID portfolioEntryId,
      @Param("shareClassFigi") String shareClassFigi,
      @Param("compositeFigi") String compositeFigi,
      @Param("mic") String mic,
      @Param("quoteCurrency") String quoteCurrency);

  /** ADR-0058 D4: borrado de cuenta. */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from PortfolioEntry e where e.userId = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
