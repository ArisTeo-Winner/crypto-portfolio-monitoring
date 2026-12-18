package com.mx.cryptomonitor.portfolio.domain.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mx.cryptomonitor.portfolio.domain.model.Portfolio;

public interface PortfolioRepository extends JpaRepository<Portfolio, UUID> {

  @Query(
      "SELECT p FROM Portfolio p WHERE p.userId = :userId AND p.deletedAt IS NULL"
          + " ORDER BY p.sortOrder ASC")
  List<Portfolio> findActiveByUser(@Param("userId") UUID userId);

  @Query(
      "SELECT p FROM Portfolio p WHERE p.portfolioId = :id AND p.userId = :userId"
          + " AND p.deletedAt IS NULL")
  Optional<Portfolio> findActiveByIdAndUser(@Param("id") UUID id, @Param("userId") UUID userId);

  @Query(
      "SELECT p FROM Portfolio p WHERE p.portfolioId = :id AND p.userId = :userId"
          + " AND p.deletedAt IS NOT NULL")
  Optional<Portfolio> findDeletedByIdAndUser(@Param("id") UUID id, @Param("userId") UUID userId);

  @Query("SELECT COUNT(p) FROM Portfolio p WHERE p.userId = :userId AND p.deletedAt IS NULL")
  long countActiveByUser(@Param("userId") UUID userId);

  @Query(
      "SELECT COUNT(p) > 0 FROM Portfolio p WHERE p.userId = :userId AND p.deletedAt IS NULL"
          + " AND LOWER(TRIM(p.name)) = LOWER(TRIM(:name))"
          + " AND (:excludeId IS NULL OR p.portfolioId <> :excludeId)")
  boolean existsActiveName(
      @Param("userId") UUID userId, @Param("name") String name, @Param("excludeId") UUID excludeId);

  @Query(
      "SELECT p FROM Portfolio p WHERE p.userId = :userId AND p.deletedAt IS NULL"
          + " AND p.isDefault = true")
  Optional<Portfolio> findActiveDefault(@Param("userId") UUID userId);

  @Query("SELECT p FROM Portfolio p WHERE p.deletedAt IS NOT NULL AND p.purgeAfter < :now")
  List<Portfolio> findPurgeable(@Param("now") OffsetDateTime now);

  /** ADR-0058 D4: borrado de cuenta. */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from Portfolio p where p.userId = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
