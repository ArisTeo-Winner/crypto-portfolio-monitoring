package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.user.api.events.EmailVerifiedEvent;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.application.service.EmailVerificationCodeStore;
import com.mx.cryptomonitor.user.application.service.EmailVerificationEmailRenderer;
import com.mx.cryptomonitor.user.application.service.EmailVerificationService;
import com.mx.cryptomonitor.user.domain.exception.EmailVerificationCodeInvalidException;
import com.mx.cryptomonitor.user.domain.exception.EmailVerificationLinkInvalidException;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class EmailVerificationServiceTest {

  @Mock private UserRepository userRepository;
  @Mock private EmailVerificationCodeStore codeStore;
  @Mock private SecureEmailSender emailSender;
  @Mock private AuditLogService auditLogService;
  @Mock private ApplicationEventPublisher eventPublisher;

  private EmailVerificationService service;
  private User user;

  @BeforeEach
  void setUp() {
    service =
        new EmailVerificationService(
            userRepository,
            codeStore,
            new EmailVerificationEmailRenderer(),
            emailSender,
            auditLogService,
            eventPublisher,
            "https://app.example.com/");
    user = new User();
    user.setId(UUID.randomUUID());
    user.setEmail("ana@example.com");
    user.setActive(true);
  }

  @Test
  void issuesAndSendsACodeToAnUnverifiedAccount() {
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    when(codeStore.issue(user.getId()))
        .thenReturn(new EmailVerificationCodeStore.Issued("123456", "LINKTOKEN"));
    when(codeStore.ttl()).thenReturn(Duration.ofMinutes(15));

    service.issueAndSend(user.getId(), "es");

    org.mockito.ArgumentCaptor<SecureEmailSender.SecureEmail> mail =
        org.mockito.ArgumentCaptor.forClass(SecureEmailSender.SecureEmail.class);
    verify(emailSender).send(mail.capture());
    assertThat(mail.getValue().text())
        .contains("123456", "https://app.example.com/es/verify-email?token=LINKTOKEN");
  }

  @Test
  void sendsNothingWhenTheEmailIsAlreadyVerified() {
    user.setEmailVerified(true);
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

    service.issueAndSend(user.getId(), "es");

    verify(codeStore, never()).issue(any());
    verify(emailSender, never()).send(any());
  }

  @Test
  void aCorrectCodeMarksTheEmailVerifiedAndAudits() {
    when(userRepository.findByEmailIgnoreCase("ana@example.com")).thenReturn(Optional.of(user));
    when(codeStore.verify(user.getId(), "123456")).thenReturn(true);

    service.verify("ana@example.com", "123456", null);

    assertThat(user.isEmailVerified()).isTrue();
    verify(userRepository).save(user);
    verify(auditLogService)
        .log(eq(AuditEventType.EMAIL_VERIFIED), any(), eq(user.getId()), any());
    verify(eventPublisher)
        .publishEvent(
            org.mockito.ArgumentMatchers.<Object>argThat(
                e ->
                    e instanceof EmailVerifiedEvent v
                        && v.userId().equals(user.getId())
                        && v.locale().equals("es")));
  }

  @Test
  void anAlreadyVerifiedAccountDoesNotPublishASecondWelcome() {
    user.setEmailVerified(true);
    when(userRepository.findByEmailIgnoreCase("ana@example.com")).thenReturn(Optional.of(user));

    service.verify("ana@example.com", "123456", null);

    verify(eventPublisher, never()).publishEvent(any(Object.class));
  }

  @Test
  void aWrongCodeFailsWithOneGenericErrorAndAudits() {
    when(userRepository.findByEmailIgnoreCase("ana@example.com")).thenReturn(Optional.of(user));
    when(codeStore.verify(user.getId(), "000000")).thenReturn(false);

    assertThatThrownBy(() -> service.verify("ana@example.com", "000000", null))
        .isInstanceOf(EmailVerificationCodeInvalidException.class);
    assertThat(user.isEmailVerified()).isFalse();
    verify(userRepository, never()).save(any());
    verify(auditLogService)
        .log(eq(AuditEventType.EMAIL_VERIFICATION_FAILED), any(), eq(user.getId()), any());
    verify(eventPublisher, never()).publishEvent(any(Object.class));
  }

  @Test
  void aValidLinkVerifiesAuditsAndPublishesWithoutASession() {
    when(codeStore.consumeLink("LINKTOKEN")).thenReturn(Optional.of(user.getId()));
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

    service.verifyLink("LINKTOKEN", null);

    assertThat(user.isEmailVerified()).isTrue();
    verify(userRepository).save(user);
    verify(auditLogService)
        .log(eq(AuditEventType.EMAIL_VERIFIED), any(), eq(user.getId()), any());
    verify(eventPublisher)
        .publishEvent(org.mockito.ArgumentMatchers.<Object>argThat(e -> e instanceof EmailVerifiedEvent));
  }

  @Test
  void anUnknownExpiredOrUsedLinkFailsWithOneGenericError() {
    when(codeStore.consumeLink("NOPE")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.verifyLink("NOPE", null))
        .isInstanceOf(EmailVerificationLinkInvalidException.class);
    verify(userRepository, never()).save(any());
    verify(eventPublisher, never()).publishEvent(any(Object.class));
  }

  @Test
  void aLinkForAnAlreadyVerifiedAccountSucceedsWithoutASecondWelcome() {
    user.setEmailVerified(true);
    when(codeStore.consumeLink("LINKTOKEN")).thenReturn(Optional.of(user.getId()));
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

    service.verifyLink("LINKTOKEN", null);

    verify(userRepository, never()).save(any());
    verify(eventPublisher, never()).publishEvent(any(Object.class));
  }

  @Test
  void aLinkForAnInactiveAccountIsRejected() {
    user.setActive(false);
    when(codeStore.consumeLink("LINKTOKEN")).thenReturn(Optional.of(user.getId()));
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

    assertThatThrownBy(() -> service.verifyLink("LINKTOKEN", null))
        .isInstanceOf(EmailVerificationLinkInvalidException.class);
    assertThat(user.isEmailVerified()).isFalse();
  }
}
