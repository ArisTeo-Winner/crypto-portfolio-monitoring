package com.mx.cryptomonitor.statementimport.application.service;

import java.time.Clock;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.shared.event.UserDataErasedEvent;
import com.mx.cryptomonitor.statementimport.application.port.in.EraseUserDataUseCase;
import com.mx.cryptomonitor.statementimport.domain.repository.StatementImportJobRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Borra los trabajos de importación del usuario, con el archivo subido guardado en la misma fila.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StatementImportErasureService implements EraseUserDataUseCase {

  private final StatementImportJobRepository jobRepository;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  @Override
  @Transactional
  public void eraseUserData(UUID userId, UUID requestId) {
    int jobs = jobRepository.deleteAllByUserId(userId);
    log.info(
        "Borrado de cuenta: {} trabajos de importación eliminados (request={})", jobs, requestId);
    eventPublisher.publishEvent(UserDataErasedEvent.of(userId, requestId, MODULE, clock.instant()));
  }
}
