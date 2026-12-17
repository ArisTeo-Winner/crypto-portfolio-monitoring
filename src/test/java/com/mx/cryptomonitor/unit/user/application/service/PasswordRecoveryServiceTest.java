package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.application.service.PasswordRecoveryService;
import com.mx.cryptomonitor.user.application.service.PasswordResetEmailRenderer;
import com.mx.cryptomonitor.user.application.service.PasswordResetTokenStore;
import com.mx.cryptomonitor.user.application.service.RefreshTokenStoreService;
import com.mx.cryptomonitor.user.domain.exception.PasswordResetTokenInvalidException;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.SessionRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class PasswordRecoveryServiceTest {

  @Mock private UserRepository userRepository;
  @Mock private SessionRepository sessionRepository;
  @Mock private PasswordResetTokenStore tokenStore;
  @Mock private SecureEmailSender mailPort;
  @Mock private RefreshTokenStoreService refreshTokenStoreService;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private AuditLogService auditLogService;
  @Mock private ApplicationEventPublisher eventPublisher;

  private PasswordRecoveryService service;
  private UUID userId;
  private User user;

  @BeforeEach
  void setUp() {
    service =
        new PasswordRecoveryService(
            userRepository,
            sessionRepository,
            tokenStore,
            new PasswordResetEmailRenderer(),
            mailPort,
            refreshTokenStoreService,
            passwordEncoder,
            auditLogService,
            Runnable::run,
            TransactionOperations.withoutTransaction(),
            eventPublisher,
            "https://app.example.com/");
    userId = UUID.randomUUID();
    user = User.builder().id(userId).email("ana@example.com").firstName("Ana").build();
  }

  @Test
  void unknownEmailSendsNothingAndIssuesNoToken() {
    when(userRepository.findByEmailIgnoreCase("nadie@example.com")).thenReturn(Optional.empty());

    service.requestReset(" Nadie@Example.com ", "es", null);

    verifyNoInteractions(tokenStore, mailPort);
    verify(auditLogService, never())
        .log(any(AuditEventType.class), anyString(), any(UUID.class), any(), any());
  }

  @Test
  void requestOnlyEnqueuesWorkInTheCallerThread() {
    List<Runnable> queued = new ArrayList<>();
    PasswordRecoveryService queueing =
        new PasswordRecoveryService(
            userRepository,
            sessionRepository,
            tokenStore,
            new PasswordResetEmailRenderer(),
            mailPort,
            refreshTokenStoreService,
            passwordEncoder,
            auditLogService,
            queued::add,
            TransactionOperations.withoutTransaction(),
            eventPublisher,
            "https://app.example.com");

    queueing.requestReset("ana@example.com", "es", null);

    assertThat(queued).hasSize(1);
    verifyNoInteractions(userRepository, tokenStore, mailPort);
  }

  @Test
  void inactiveAccountSendsNothing() {
    user.setActive(false);
    when(userRepository.findByEmailIgnoreCase("ana@example.com")).thenReturn(Optional.of(user));

    service.requestReset("ana@example.com", "es", null);

    verifyNoInteractions(tokenStore, mailPort);
  }

  @Test
  void knownEmailGetsALinkToTheLocalizedResetPage() {
    when(userRepository.findByEmailIgnoreCase("ana@example.com")).thenReturn(Optional.of(user));
    when(tokenStore.issue(userId)).thenReturn(Optional.of("tok-123_ABC"));
    when(tokenStore.ttl()).thenReturn(Duration.ofMinutes(30));

    service.requestReset("Ana@Example.com", "en", null);

    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(mailPort).send(mail.capture());
    assertThat(mail.getValue().to()).isEqualTo("ana@example.com");
    assertThat(mail.getValue().subject()).isEqualTo("Reset your password");
    assertThat(mail.getValue().text())
        .contains("https://app.example.com/en/reset-password?token=tok-123_ABC")
        .contains("30 minutes");
    assertThat(mail.getValue().toString()).doesNotContain("tok-123_ABC", "ana@example.com");
    verify(auditLogService)
        .log(eq(AuditEventType.PASSWORD_RESET_REQUESTED), anyString(), eq(userId), any(), any());
  }

  @Test
  void whenTheUserAlreadyHasTheMaximumOfLiveLinksNothingIsSent() {
    when(userRepository.findByEmailIgnoreCase("ana@example.com")).thenReturn(Optional.of(user));
    when(tokenStore.issue(userId)).thenReturn(Optional.empty());

    service.requestReset("ana@example.com", "es", null);

    verifyNoInteractions(mailPort);
    verify(auditLogService, never())
        .log(any(AuditEventType.class), anyString(), any(UUID.class), any(), any());
  }

  @Test
  void missingOrUnknownLocaleFallsBackToSpanish() {
    when(userRepository.findByEmailIgnoreCase("ana@example.com")).thenReturn(Optional.of(user));
    when(tokenStore.issue(userId)).thenReturn(Optional.of("t"));
    when(tokenStore.ttl()).thenReturn(Duration.ofMinutes(30));

    service.requestReset("ana@example.com", null, null);

    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(mailPort).send(mail.capture());
    assertThat(mail.getValue().subject()).isEqualTo("Restablece tu contraseña");
    assertThat(mail.getValue().text())
        .contains("https://app.example.com/es/reset-password?token=t");
  }

  @Test
  void invalidTokenIsRejectedAndAuditedWithoutTouchingTheAccount() {
    when(tokenStore.consume("bad")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.resetPassword("bad", "N3w!Passw0rd", null))
        .isInstanceOf(PasswordResetTokenInvalidException.class);

    verify(auditLogService)
        .log(eq(AuditEventType.PASSWORD_RESET_FAILED), anyString(), isNull(), isNull());
    verify(userRepository, never()).save(any());
    verifyNoInteractions(refreshTokenStoreService, sessionRepository);
  }

  @Test
  void validTokenSetsThePasswordAndClosesEverySession() {
    when(tokenStore.consume("good")).thenReturn(Optional.of(userId));
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));
    when(passwordEncoder.encode("N3w!Passw0rd")).thenReturn("bcrypt-hash");

    service.resetPassword("good", "N3w!Passw0rd", null);

    assertThat(user.getPasswordHash()).isEqualTo("bcrypt-hash");
    verify(userRepository).save(user);
    verify(refreshTokenStoreService).revokeAllByUserId(userId);
    verify(sessionRepository).deactivateAllActiveByUserId(eq(userId), any());
    verify(auditLogService)
        .log(eq(AuditEventType.PASSWORD_RESET_SUCCESS), anyString(), eq(userId), isNull());
  }

  @Test
  void googleAccountWithoutPasswordCanSetOne() {
    user.setPasswordHash(null);
    when(tokenStore.consume("good")).thenReturn(Optional.of(userId));
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));
    when(passwordEncoder.encode("N3w!Passw0rd")).thenReturn("bcrypt-hash");

    service.resetPassword("good", "N3w!Passw0rd", null);

    assertThat(user.getPasswordHash()).isEqualTo("bcrypt-hash");
  }

  @Test
  void tokenForADeactivatedAccountIsRejected() {
    user.setActive(false);
    when(tokenStore.consume("good")).thenReturn(Optional.of(userId));
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));

    assertThatThrownBy(() -> service.resetPassword("good", "N3w!Passw0rd", null))
        .isInstanceOf(PasswordResetTokenInvalidException.class);
    verify(userRepository, never()).save(any());
  }
}
