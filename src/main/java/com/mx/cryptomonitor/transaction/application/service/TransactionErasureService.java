package com.mx.cryptomonitor.transaction.application.service;

import java.time.Clock;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.shared.event.UserDataErasedEvent;
import com.mx.cryptomonitor.transaction.application.port.in.EraseUserDataUseCase;
import com.mx.cryptomonitor.transaction.domain.repository.DividendDetailRepository;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionIdempotencyRecordRepository;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Borra las transacciones del usuario y lo que cuelga de ellas. */
@Service
@RequiredArgsConstructor
@Slf4j
public class TransactionErasureService implements EraseUserDataUseCase {

  private final TransactionRepository transactionRepository;
  private final DividendDetailRepository dividendDetailRepository;
  private final TransactionIdempotencyRecordRepository idempotencyRepository;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  @Override
  @Transactional
  public void eraseUserData(UUID userId, UUID requestId) {
    // Primero el detalle: no todas las bases tienen la cascada de dividend_detail.
    int dividends = dividendDetailRepository.deleteAllByUserId(userId);
    int keys = idempotencyRepository.deleteAllByUserId(userId);
    int transactions = transactionRepository.deleteAllByUserId(userId);
    log.info(
        "Borrado de cuenta: {} transacciones, {} dividendos, {} llaves (request={})",
        transactions,
        dividends,
        keys,
        requestId);
    eventPublisher.publishEvent(UserDataErasedEvent.of(userId, requestId, MODULE, clock.instant()));
  }
}
