package com.mx.cryptomonitor.user.application.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.user.api.events.AccountErasedEvent;
import com.mx.cryptomonitor.user.api.events.AccountErasureRequestedEvent;
import com.mx.cryptomonitor.user.application.port.in.AdvanceAccountErasureUseCase;
import com.mx.cryptomonitor.user.application.port.in.RecordModuleErasureUseCase;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionRequest;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionStatus;
import com.mx.cryptomonitor.user.domain.model.AccountErasureStep;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.model.UserStatus;
import com.mx.cryptomonitor.user.domain.repository.AccountDeletionRequestRepository;
import com.mx.cryptomonitor.user.domain.repository.AccountErasureStepRepository;
import com.mx.cryptomonitor.user.domain.repository.SessionRepository;
import com.mx.cryptomonitor.user.domain.repository.UserAuthProviderRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Orquesta la saga de borrado de cuenta (ADR-0058 D4, enmienda F2).
 *
 * <p>Los módulos borran <b>uno a la vez</b>, en el orden de {@code
 * account.deletion.erasure-modules}: {@code transaction.portfolio_id} apunta a {@code portfolios},
 * así que {@code portfolio} no puede borrar mientras queden transacciones, y una importación en
 * curso podría crear transacciones nuevas. Cada módulo recibe su turno por {@link
 * AccountErasureRequestedEvent} y lo confirma con {@code UserDataErasedEvent}; ambos viajan por el
 * outbox de Modulith.
 *
 * <p>Al final {@code user} borra lo suyo y deja la fila {@code users} como lápida anónima. El
 * correo C3 se envía después del commit a la dirección leída antes de anonimizarla.
 */
@Service
@Slf4j
public class AccountErasureCoordinator
    implements AdvanceAccountErasureUseCase, RecordModuleErasureUseCase {

  private final AccountDeletionRequestRepository deletionRepository;
  private final AccountErasureStepRepository stepRepository;
  private final UserRepository userRepository;
  private final SessionRepository sessionRepository;
  private final UserAuthProviderRepository authProviderRepository;
  private final RefreshTokenStoreService refreshTokenStoreService;
  private final AuditLogService auditLogService;
  private final AccountDeletionEmailRenderer renderer;
  private final SecureEmailSender emailSender;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;
  private final List<String> modules;
  private final Duration stepTimeout;
  private final int maxRetries;
  private final int batchSize;

  public AccountErasureCoordinator(
      AccountDeletionRequestRepository deletionRepository,
      AccountErasureStepRepository stepRepository,
      UserRepository userRepository,
      SessionRepository sessionRepository,
      UserAuthProviderRepository authProviderRepository,
      RefreshTokenStoreService refreshTokenStoreService,
      AuditLogService auditLogService,
      AccountDeletionEmailRenderer renderer,
      SecureEmailSender emailSender,
      ApplicationEventPublisher eventPublisher,
      Clock clock,
      @Value("${account.deletion.erasure-modules:statementimport,transaction,portfolio}")
          List<String> modules,
      @Value("${account.deletion.erasure-step-timeout:PT24H}") Duration stepTimeout,
      @Value("${account.deletion.erasure-max-retries:3}") int maxRetries,
      @Value("${account.deletion.erasure-batch-size:50}") int batchSize) {
    this.deletionRepository = deletionRepository;
    this.stepRepository = stepRepository;
    this.userRepository = userRepository;
    this.sessionRepository = sessionRepository;
    this.authProviderRepository = authProviderRepository;
    this.refreshTokenStoreService = refreshTokenStoreService;
    this.auditLogService = auditLogService;
    this.renderer = renderer;
    this.emailSender = emailSender;
    this.eventPublisher = eventPublisher;
    this.clock = clock;
    this.modules = modules.stream().map(String::trim).filter(m -> !m.isEmpty()).toList();
    this.stepTimeout = stepTimeout;
    this.maxRetries = maxRetries;
    this.batchSize = batchSize;
  }

  @Override
  @Transactional(readOnly = true)
  public List<UUID> findDueRequests() {
    return deletionRepository.findDueIds(clock.instant(), Limit.of(batchSize));
  }

  @Override
  @Transactional(readOnly = true)
  public List<UUID> findStalledRequests() {
    return deletionRepository.findStalledIds(
        clock.instant().minus(stepTimeout), Limit.of(batchSize));
  }

  @Override
  @Transactional
  public void startErasure(UUID requestId) {
    Instant now = clock.instant();
    AccountDeletionRequest request = deletionRepository.findById(requestId).orElse(null);
    if (request == null
        || request.getStatus() != AccountDeletionStatus.DELETION_PENDING
        || now.isBefore(request.getScheduledFor())) {
      return;
    }
    request.startErasure(now);
    userRepository
        .findById(request.getUserId())
        .ifPresent(user -> user.setStatus(UserStatus.ERASING));
    log.info("Borrado de cuenta iniciado (request={})", requestId);
    dispatchNext(request, now);
  }

  @Override
  @Transactional
  public void retryStalled(UUID requestId) {
    Instant now = clock.instant();
    AccountDeletionRequest request = deletionRepository.findById(requestId).orElse(null);
    if (request == null
        || request.getStatus() != AccountDeletionStatus.ERASING
        || request.getAlertedAt() != null
        || !request.isStalled(now, stepTimeout)) {
      return;
    }
    if (request.getDispatchAttempts() > maxRetries) {
      request.markAlerted(now);
      auditLogService.log(
          AuditEventType.ACCOUNT_ERASURE_FAILED,
          "Borrado atorado en " + request.getDispatchedModule() + " (request=" + requestId + ")",
          request.getUserId(),
          null);
      log.error(
          "ADMIN_ALERT borrado de cuenta atorado: el módulo {} no confirmó tras {} intentos"
              + " (request={})",
          request.getDispatchedModule(),
          request.getDispatchAttempts(),
          requestId);
      return;
    }
    log.warn(
        "Reintento del borrado: el módulo {} no confirmó a tiempo (request={}, intento={})",
        request.getDispatchedModule(),
        requestId,
        request.getDispatchAttempts() + 1);
    dispatchNext(request, now);
  }

  @Override
  @Transactional
  public void recordModuleErased(UUID requestId, UUID userId, String module) {
    AccountDeletionRequest request = deletionRepository.findById(requestId).orElse(null);
    if (request == null || request.getStatus() != AccountDeletionStatus.ERASING) {
      return;
    }
    if (!request.getUserId().equals(userId) || !modules.contains(module)) {
      log.warn("Confirmación de borrado descartada: no corresponde (request={})", requestId);
      return;
    }
    if (stepRepository.existsById(new AccountErasureStep.Key(requestId, module))) {
      return;
    }
    Instant now = clock.instant();
    stepRepository.save(AccountErasureStep.done(requestId, module, now));
    if (module.equals(request.getDispatchedModule())) {
      dispatchNext(request, now);
    }
  }

  /** Pide su turno al primer módulo sin confirmar o, si ya confirmaron todos, cierra la saga. */
  private void dispatchNext(AccountDeletionRequest request, Instant now) {
    Set<String> done =
        stepRepository.findByRequestId(request.getId()).stream()
            .map(AccountErasureStep::getModule)
            .collect(Collectors.toSet());
    String next = modules.stream().filter(m -> !done.contains(m)).findFirst().orElse(null);
    if (next == null) {
      finish(request.getId(), request.getUserId(), request.getLocale(), now);
      return;
    }
    request.dispatch(next, now);
    eventPublisher.publishEvent(
        AccountErasureRequestedEvent.of(request.getUserId(), request.getId(), next, now));
  }

  private void finish(UUID requestId, UUID userId, String locale, Instant now) {
    String email = userRepository.findById(userId).map(User::getEmail).orElse(null);

    // Las borradas masivas limpian el contexto de persistencia: las entidades se leen después.
    sessionRepository.deleteAllByUserId(userId);
    authProviderRepository.deleteAllByUserId(userId);
    auditLogService.detachUserFromAuditLogs(userId);

    userRepository.findById(userId).ifPresent(user -> user.anonymize(now));
    deletionRepository.findById(requestId).orElseThrow().markErased(now);

    eventPublisher.publishEvent(AccountErasedEvent.of(userId, requestId, now));
    // Sin userId: la bitácora ya no se liga a la cuenta borrada (ADR-0058 D5).
    auditLogService.log(
        AuditEventType.ACCOUNT_ERASURE_COMPLETED,
        "Cuenta borrada (request=" + requestId + ")",
        null,
        null);
    log.info("Borrado de cuenta terminado (request={})", requestId);

    AfterCommit.run(
        () -> {
          refreshTokenStoreService.revokeAllByUserId(userId);
          if (email != null) {
            try {
              emailSender.send(renderer.deleted(email, locale));
            } catch (RuntimeException ex) {
              log.warn(
                  "No se pudo enviar el aviso de cuenta borrada (request={}): {}",
                  requestId,
                  ex.getClass().getSimpleName());
            }
          }
        });
  }
}
