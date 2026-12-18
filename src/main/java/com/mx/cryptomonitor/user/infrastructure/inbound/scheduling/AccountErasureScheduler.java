package com.mx.cryptomonitor.user.infrastructure.inbound.scheduling;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.user.application.port.in.AdvanceAccountErasureUseCase;
import com.mx.cryptomonitor.user.application.port.out.ErasureJobLock;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Arranca los borrados vencidos y reintenta los atorados (ADR-0058 D4 pasos 1 y 5). El candado
 * evita que dos instancias procesen la misma solicitud; el {@code @Version} del agregado cubre el
 * resto.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(
    name = "account.deletion.erasure-scheduler.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class AccountErasureScheduler {

  private static final Duration LOCK_TTL = Duration.ofMinutes(10);

  private final AdvanceAccountErasureUseCase erasure;
  private final ErasureJobLock lock;

  @Scheduled(
      fixedDelayString = "${account.deletion.erasure-poll-interval:PT15M}",
      initialDelayString = "${account.deletion.erasure-initial-delay:PT1M}")
  public void tick() {
    Optional<String> owner = lock.tryAcquire(LOCK_TTL);
    if (owner.isEmpty()) {
      return;
    }
    try {
      each(erasure.findDueRequests(), erasure::startErasure, "arrancar");
      each(erasure.findStalledRequests(), erasure::retryStalled, "reintentar");
    } finally {
      lock.release(owner.get());
    }
  }

  private static void each(List<UUID> requestIds, Consumer<UUID> action, String what) {
    for (UUID requestId : requestIds) {
      try {
        action.accept(requestId);
      } catch (RuntimeException ex) {
        log.warn(
            "No se pudo {} el borrado de la solicitud {}: {}",
            what,
            requestId,
            ex.getClass().getSimpleName());
      }
    }
  }
}
