package com.mx.cryptomonitor.portfolio.application.service;

import java.time.Clock;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.portfolio.application.port.in.EraseUserDataUseCase;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioHistoryStorePort;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioIdempotencyRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.shared.event.UserDataErasedEvent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Borra los portafolios del usuario, sus posiciones y el historial de valor en Redis. */
@Service
@RequiredArgsConstructor
@Slf4j
public class PortfolioErasureService implements EraseUserDataUseCase {

  private final PortfolioEntryRepository entryRepository;
  private final PortfolioIdempotencyRepository idempotencyRepository;
  private final PortfolioRepository portfolioRepository;
  private final PortfolioHistoryStorePort historyStore;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  @Override
  @Transactional
  public void eraseUserData(UUID userId, UUID requestId) {
    // Va después de transaction: transaction.portfolio_id apunta a portfolios (ADR-0058 D4).
    int entries = entryRepository.deleteAllByUserId(userId);
    int keys = idempotencyRepository.deleteAllByUserId(userId);
    int portfolios = portfolioRepository.deleteAllByUserId(userId);
    historyStore.deleteEquityHistory(userId);
    log.info(
        "Borrado de cuenta: {} portafolios, {} posiciones, {} llaves (request={})",
        portfolios,
        entries,
        keys,
        requestId);
    eventPublisher.publishEvent(UserDataErasedEvent.of(userId, requestId, MODULE, clock.instant()));
  }
}
