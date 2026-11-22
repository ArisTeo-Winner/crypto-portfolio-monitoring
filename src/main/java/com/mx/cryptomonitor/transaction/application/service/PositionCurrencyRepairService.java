package com.mx.cryptomonitor.transaction.application.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.transaction.application.port.in.PositionCurrencyRepairUseCase;
import com.mx.cryptomonitor.transaction.application.port.out.PortfolioProjectionSyncPort;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

import lombok.RequiredArgsConstructor;

/**
 * La migración de ADR-0032 D2 marcó USD todas las posiciones existentes, pero las de FOREX y bonos
 * ya guardaban pesos. SQL no puede corregirlas: el costo depende de ventas, splits y comisiones, y
 * eso solo lo sabe el motor. Se recalculan desde las operaciones, que son la fuente de verdad.
 */
@Service
@RequiredArgsConstructor
public class PositionCurrencyRepairService implements PositionCurrencyRepairUseCase {

  private final TransactionRepository transactionRepository;
  private final PortfolioProjectionSyncPort portfolioProjectionSync;
  private final TransactionListingIdentityService listingIdentity;

  /**
   * Usuarios con operaciones cuya posición solo existe en otra moneda, o que siguen enlazadas a una
   * posición que ya no es la suya: sin el enlace, la posición no recibe su bolsa.
   */
  @Override
  @Transactional(readOnly = true)
  public Set<UUID> usersWithMislabeledPositions() {
    Set<UUID> users = new LinkedHashSet<>();
    for (Object[] row : transactionRepository.findDistinctNonDollarPositions()) {
      UUID userId = (UUID) row[0];
      String symbol = (String) row[1];
      Optional<UUID> position =
          portfolioProjectionSync.resolvePortfolioEntryId(userId, symbol, (String) row[2]);
      boolean misplaced =
          position.isPresent()
              ? !position.get().equals(row[3])
              : portfolioProjectionSync.resolvePortfolioEntryId(userId, symbol).isPresent();
      if (misplaced) {
        users.add(userId);
      }
    }
    return users;
  }

  @Override
  @Transactional
  public void repair(UUID userId) {
    portfolioProjectionSync.reconcileUserPortfolio(userId);

    List<Transaction> relinked = new ArrayList<>();
    Set<UUID> positions = new LinkedHashSet<>();
    for (Transaction transaction :
        transactionRepository.findByUserIdOrderByTransactionDateAscCreatedAtAsc(userId)) {
      if ("DIVIDEND".equalsIgnoreCase(transaction.getTransactionType())) {
        continue;
      }
      portfolioProjectionSync
          .resolvePortfolioEntryId(userId, transaction.getAssetSymbol(), transaction.getCurrency())
          .ifPresent(
              id -> {
                transaction.setPortfolioEntryId(id);
                relinked.add(transaction);
                positions.add(id);
              });
    }
    transactionRepository.saveAll(relinked);
    positions.forEach(listingIdentity::refreshPosition);
  }
}
