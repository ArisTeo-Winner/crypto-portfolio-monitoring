package com.mx.cryptomonitor.transaction.domain.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;

@Repository
public interface TransactionRepository
    extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {
  List<Transaction> findByUserId(UUID userId, Sort sort);

  List<Transaction> findByUserIdOrderByTransactionDateAscCreatedAtAsc(UUID userId);

  List<Transaction> findByUserIdAndPortfolioIdInOrderByTransactionDateAscCreatedAtAsc(
      UUID userId, Collection<UUID> portfolioIds);

  List<Transaction> findByUserIdAndAssetSymbol(UUID userId, String assetSymbol, Sort sort);

  List<Transaction> findByUserIdAndAssetSymbolOrderByTransactionDateAscCreatedAtAsc(
      UUID userId, String assetSymbol);

  List<Transaction> findByUserIdAndAssetSymbolAndPortfolioIdInOrderByTransactionDateAscCreatedAtAsc(
      UUID userId, String assetSymbol, Collection<UUID> portfolioIds);

  List<Transaction> findByAssetSymbolOrderByTransactionDateAscCreatedAtAsc(String assetSymbol);

  List<Transaction> findByUserIdAndAssetType(UUID userId, AssetType assetType, Sort sort);

  List<Transaction> findByUserIdAndTransactionType(UUID userId, String transactionType, Sort sort);

  Optional<Transaction> findByTransactionIdAndUserId(UUID transactionId, UUID userId);

  @Query(
      "SELECT t FROM Transaction t WHERE t.user.id = :userId AND t.assetSymbol = :assetSymbol AND t.assetType = :assetType AND t.transactionType = :transactionType ORDER BY t.transactionDate DESC, t.createdAt DESC")
  List<Transaction> findByUserIdAndAssetSymbolAndAssetTypeAndTransactionType(
      @Param("userId") UUID userId,
      @Param("assetSymbol") String assetSymbol,
      @Param("assetType") AssetType assetType,
      @Param("transactionType") String transactionType);

  @Query("SELECT COUNT(t) FROM Transaction t WHERE t.user.id = :userId AND t.portfolioId = :pid")
  long countByUserAndPortfolio(@Param("userId") UUID userId, @Param("pid") UUID portfolioId);

  // Nativas: @SQLRestriction ocultaría las filas ya borradas lógicamente al restaurarlas.
  @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
  @Query(
      value =
          "UPDATE transaction SET deleted_at = :at WHERE user_id = :userId"
              + " AND portfolio_id = :pid AND deleted_at IS NULL",
      nativeQuery = true)
  int softDeleteByPortfolio(
      @Param("userId") UUID userId, @Param("pid") UUID portfolioId, @Param("at") OffsetDateTime at);

  @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
  @Query(
      value =
          "UPDATE transaction SET deleted_at = NULL WHERE user_id = :userId"
              + " AND portfolio_id = :pid AND deleted_at IS NOT NULL",
      nativeQuery = true)
  int restoreByPortfolio(@Param("userId") UUID userId, @Param("pid") UUID portfolioId);

  @Query("SELECT DISTINCT t.assetSymbol FROM Transaction t WHERE t.currency = 'MXN'")
  List<String> findDistinctMxnSymbols();

  /** (usuario, símbolo, moneda, posición enlazada) de las operaciones que no son en dólares. */
  @Query(
      "SELECT DISTINCT t.user.id, t.assetSymbol, t.currency, t.portfolioEntryId"
          + " FROM Transaction t"
          + " WHERE t.currency IS NOT NULL AND UPPER(TRIM(t.currency)) NOT IN ('', 'USD')"
          + " AND UPPER(t.transactionType) <> 'DIVIDEND'")
  List<Object[]> findDistinctNonDollarPositions();

  // ADR-0040 F2: operaciones de un valor que aún no tienen identidad de listado.
  List<Transaction> findByAssetSymbolAndAssetTypeInAndCompositeFigiIsNull(
      String assetSymbol, Collection<AssetType> assetTypes);

  List<Transaction> findByPortfolioEntryIdAndAssetTypeIn(
      UUID portfolioEntryId, Collection<AssetType> assetTypes);

  /** Combinaciones distintas (símbolo, tipo, bolsa, moneda) que faltan por identificar. */
  @Query(
      "SELECT DISTINCT t.assetSymbol, t.assetType, t.exchange, t.currency FROM Transaction t"
          + " WHERE t.compositeFigi IS NULL AND t.assetType IN :assetTypes")
  List<Object[]> findDistinctListingsWithoutIdentity(
      @Param("assetTypes") Collection<AssetType> assetTypes);

  @Query(
      "SELECT DISTINCT t.portfolioEntryId FROM Transaction t"
          + " WHERE t.compositeFigi IS NOT NULL AND t.assetType IN :assetTypes")
  List<UUID> findPortfolioEntryIdsWithIdentity(
      @Param("assetTypes") Collection<AssetType> assetTypes);

  /**
   * Compras y ventas del usuario en una ventana: (broker, moneda, monto, cantidad). Insumo del
   * escalón de comisión (ADR-0047 D2); usa el índice (user_id, broker, transaction_date).
   */
  @Query(
      "SELECT t.broker, t.currency, t.totalValue, t.quantity FROM Transaction t"
          + " WHERE t.user.id = :userId AND t.transactionType IN ('BUY', 'SELL')"
          + " AND t.transactionDate >= :from AND t.transactionDate < :to")
  List<Object[]> findTierTrades(
      @Param("userId") UUID userId,
      @Param("from") OffsetDateTime from,
      @Param("to") OffsetDateTime to);

  /** ADR-0058 D4: borrado de cuenta. */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from Transaction t where t.user.id = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
