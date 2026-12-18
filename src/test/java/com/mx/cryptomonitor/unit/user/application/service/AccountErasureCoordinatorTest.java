package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.mx.cryptomonitor.shared.infrastructure.outbound.mail.MustacheEmailTemplateRenderer;
import com.mx.cryptomonitor.user.api.events.AccountErasedEvent;
import com.mx.cryptomonitor.user.api.events.AccountErasureRequestedEvent;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.application.service.AccountDeletionEmailRenderer;
import com.mx.cryptomonitor.user.application.service.AccountErasureCoordinator;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.application.service.RefreshTokenStoreService;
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

@ExtendWith(MockitoExtension.class)
class AccountErasureCoordinatorTest {

  private static final Instant REQUESTED = Instant.parse("2026-12-01T12:00:00Z");
  private static final Duration GRACE = Duration.ofDays(14);
  private static final Instant NOW = REQUESTED.plus(GRACE).plusSeconds(60);
  private static final List<String> MODULES =
      List.of("statementimport", "transaction", "portfolio");

  @Mock private AccountDeletionRequestRepository deletionRepository;
  @Mock private AccountErasureStepRepository stepRepository;
  @Mock private UserRepository userRepository;
  @Mock private SessionRepository sessionRepository;
  @Mock private UserAuthProviderRepository authProviderRepository;
  @Mock private RefreshTokenStoreService refreshTokenStoreService;
  @Mock private AuditLogService auditLogService;
  @Mock private SecureEmailSender emailSender;
  @Mock private ApplicationEventPublisher eventPublisher;

  private AccountErasureCoordinator coordinator;
  private User user;
  private AccountDeletionRequest request;
  private final List<AccountErasureStep> steps = new ArrayList<>();

  @BeforeEach
  void setUp() {
    coordinator =
        new AccountErasureCoordinator(
            deletionRepository,
            stepRepository,
            userRepository,
            sessionRepository,
            authProviderRepository,
            refreshTokenStoreService,
            auditLogService,
            new AccountDeletionEmailRenderer(new MustacheEmailTemplateRenderer()),
            emailSender,
            eventPublisher,
            Clock.fixed(NOW, ZoneOffset.UTC),
            MODULES,
            Duration.ofHours(24),
            3,
            50);
    user = new User();
    user.setId(UUID.randomUUID());
    user.setUsername("ana");
    user.setEmail("ana@example.com");
    user.setFirstName("Ana");
    user.setPasswordHash("$2a$10$hash");
    user.setStatus(UserStatus.DELETION_PENDING);
    request = AccountDeletionRequest.schedule(user.getId(), "es", REQUESTED, GRACE, "hash");
  }

  private void requestIsStored() {
    when(deletionRepository.findById(request.getId())).thenReturn(Optional.of(request));
  }

  private void stepsAreStored() {
    when(stepRepository.findByRequestId(request.getId())).thenReturn(steps);
  }

  private String lastRequestedModule() {
    ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
    verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(event.capture());
    Object last = event.getAllValues().get(event.getAllValues().size() - 1);
    assertThat(last).isInstanceOf(AccountErasureRequestedEvent.class);
    return ((AccountErasureRequestedEvent) last).module();
  }

  @Test
  void startErasureLocksTheAccountAndAsksTheFirstModule() {
    requestIsStored();
    stepsAreStored();
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

    coordinator.startErasure(request.getId());

    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.ERASING);
    assertThat(user.getStatus()).isEqualTo(UserStatus.ERASING);
    assertThat(lastRequestedModule()).isEqualTo("statementimport");
    assertThat(request.getDispatchAttempts()).isEqualTo(1);
  }

  @Test
  void startErasureBeforeTheGraceEndsDoesNothing() {
    AccountDeletionRequest early =
        AccountDeletionRequest.schedule(user.getId(), "es", NOW.minusSeconds(60), GRACE, "h2");
    when(deletionRepository.findById(early.getId())).thenReturn(Optional.of(early));

    coordinator.startErasure(early.getId());

    assertThat(early.getStatus()).isEqualTo(AccountDeletionStatus.DELETION_PENDING);
    verify(eventPublisher, never()).publishEvent(any());
  }

  @Test
  void modulesEraseOneAfterAnotherInTheConfiguredOrder() {
    requestIsStored();
    stepsAreStored();
    request.startErasure(NOW);
    request.dispatch("statementimport", NOW);
    steps.add(AccountErasureStep.done(request.getId(), "statementimport", NOW));

    coordinator.recordModuleErased(request.getId(), user.getId(), "statementimport");

    verify(stepRepository).save(any(AccountErasureStep.class));
    assertThat(lastRequestedModule()).isEqualTo("transaction");
  }

  @Test
  void aRepeatedConfirmationIsIgnored() {
    requestIsStored();
    request.startErasure(NOW);
    request.dispatch("transaction", NOW);
    when(stepRepository.existsById(new AccountErasureStep.Key(request.getId(), "statementimport")))
        .thenReturn(true);

    coordinator.recordModuleErased(request.getId(), user.getId(), "statementimport");

    verify(stepRepository, never()).save(any());
    verify(eventPublisher, never()).publishEvent(any());
  }

  @Test
  void aConfirmationForAnotherUserOrUnknownModuleIsIgnored() {
    requestIsStored();
    request.startErasure(NOW);

    coordinator.recordModuleErased(request.getId(), UUID.randomUUID(), "transaction");
    coordinator.recordModuleErased(request.getId(), user.getId(), "billing");

    verify(stepRepository, never()).save(any());
  }

  @Test
  void theLastModuleClosesTheSagaAndLeavesAnAnonymousTombstone() {
    requestIsStored();
    stepsAreStored();
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    request.startErasure(NOW);
    request.dispatch("portfolio", NOW);
    for (String module : MODULES) {
      steps.add(AccountErasureStep.done(request.getId(), module, NOW));
    }

    coordinator.recordModuleErased(request.getId(), user.getId(), "portfolio");

    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.ERASED);
    assertThat(user.getStatus()).isEqualTo(UserStatus.ERASED);
    assertThat(user.getEmail()).isEqualTo("deleted+" + user.getId() + "@invalid");
    assertThat(user.getUsername()).isEqualTo("deleted-" + user.getId());
    assertThat(user.getPasswordHash()).isNull();
    assertThat(user.getFirstName()).isNull();
    assertThat(user.getErasedAt()).isEqualTo(NOW);

    verify(sessionRepository).deleteAllByUserId(user.getId());
    verify(authProviderRepository).deleteAllByUserId(user.getId());
    verify(auditLogService).detachUserFromAuditLogs(user.getId());
    verify(auditLogService)
        .log(eq(AuditEventType.ACCOUNT_ERASURE_COMPLETED), anyString(), isNull(), isNull());
    verify(eventPublisher).publishEvent(any(AccountErasedEvent.class));
    verify(refreshTokenStoreService).revokeAllByUserId(user.getId());

    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(emailSender).send(mail.capture());
    assertThat(mail.getValue().to()).isEqualTo("ana@example.com");
    assertThat(mail.getValue().subject()).isEqualTo("Tu cuenta fue eliminada");
  }

  @Test
  void aStalledModuleIsAskedAgain() {
    // La gracia venció hace días: el turno se pidió hace 30 h.
    request =
        AccountDeletionRequest.schedule(
            user.getId(), "es", REQUESTED.minus(Duration.ofDays(3)), GRACE, "hash");
    requestIsStored();
    stepsAreStored();
    request.startErasure(NOW.minus(Duration.ofHours(30)));
    request.dispatch("statementimport", NOW.minus(Duration.ofHours(30)));

    coordinator.retryStalled(request.getId());

    assertThat(lastRequestedModule()).isEqualTo("statementimport");
    assertThat(request.getDispatchAttempts()).isEqualTo(2);
  }

  @Test
  void afterThreeRetriesAnAdminIsAlertedOnceAndTheRequestWaits() {
    // La gracia venció hace días: el turno se pidió hace 30 h.
    request =
        AccountDeletionRequest.schedule(
            user.getId(), "es", REQUESTED.minus(Duration.ofDays(3)), GRACE, "hash");
    requestIsStored();
    Instant old = NOW.minus(Duration.ofHours(30));
    request.startErasure(old);
    for (int i = 0; i < 4; i++) {
      request.dispatch("transaction", old);
    }

    coordinator.retryStalled(request.getId());
    coordinator.retryStalled(request.getId());

    assertThat(request.getAlertedAt()).isEqualTo(NOW);
    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.ERASING);
    verify(auditLogService)
        .log(eq(AuditEventType.ACCOUNT_ERASURE_FAILED), anyString(), eq(user.getId()), isNull());
    verify(eventPublisher, never()).publishEvent(any());
  }
}
