package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.shared.infrastructure.outbound.mail.MustacheEmailTemplateRenderer;
import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionChallengeResponse;
import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionScheduledResponse;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore.Challenge;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore.CodeCheck;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore.Issued;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.application.service.AccountDeletionEmailRenderer;
import com.mx.cryptomonitor.user.application.service.AccountDeletionService;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.application.service.RefreshTokenHashService;
import com.mx.cryptomonitor.user.application.service.RefreshTokenStoreService;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionCancelLinkInvalidException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionCodeInvalidException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionConfirmationMismatchException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionLinkInvalidException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionNoActiveChallengeException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionStateException;
import com.mx.cryptomonitor.user.domain.exception.EmailNotVerifiedException;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionRequest;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionStatus;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.model.UserStatus;
import com.mx.cryptomonitor.user.domain.repository.AccountDeletionRequestRepository;
import com.mx.cryptomonitor.user.domain.repository.SessionRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class AccountDeletionServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
  private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  @Mock private UserRepository userRepository;
  @Mock private AccountDeletionRequestRepository deletionRepository;
  @Mock private AccountDeletionChallengeStore challengeStore;
  @Mock private SecureEmailSender emailSender;
  @Mock private SessionRepository sessionRepository;
  @Mock private RefreshTokenStoreService refreshTokenStoreService;
  @Mock private AuditLogService auditLogService;

  private final RefreshTokenHashService hashService = new RefreshTokenHashService(SECRET);
  private AccountDeletionService service;
  private User user;

  @BeforeEach
  void setUp() {
    service =
        new AccountDeletionService(
            userRepository,
            deletionRepository,
            challengeStore,
            new AccountDeletionEmailRenderer(new MustacheEmailTemplateRenderer()),
            emailSender,
            sessionRepository,
            refreshTokenStoreService,
            hashService,
            auditLogService,
            Clock.fixed(NOW, ZoneOffset.UTC),
            Duration.ofDays(14),
            "https://app.example.com/");
    user = new User();
    user.setId(UUID.randomUUID());
    user.setEmail("panzhert@gmail.com");
    user.setEmailVerified(true);
    user.setTimezone("America/Mexico_City");
  }

  private void userIsFoundByEmail() {
    when(userRepository.findByEmailIgnoreCase("panzhert@gmail.com")).thenReturn(Optional.of(user));
  }

  private Challenge challenge(int resendsRemaining) {
    return new Challenge("es", NOW.plusSeconds(900), NOW.plusSeconds(60), resendsRemaining);
  }

  @Test
  void requestWithTheExactPhraseSendsCodeAndLinkToTheVerifiedEmail() {
    userIsFoundByEmail();
    when(challengeStore.issue(user.getId(), "es", NOW))
        .thenReturn(new Issued("123456", "link-token-value", challenge(3)));
    when(challengeStore.ttl()).thenReturn(Duration.ofMinutes(15));

    AccountDeletionChallengeResponse response =
        service.request("panzhert@gmail.com", "ELIMINAR MI CUENTA", "es", null);

    assertThat(response.status()).isEqualTo("CHALLENGE_SENT");
    assertThat(response.maskedEmail()).isEqualTo("p***rt@gmail.com");
    assertThat(response.expiresInSeconds()).isEqualTo(900);
    assertThat(response.resendAvailableInSeconds()).isEqualTo(60);
    assertThat(response.resendsRemaining()).isEqualTo(3);

    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(emailSender).send(mail.capture());
    assertThat(mail.getValue().to()).isEqualTo("panzhert@gmail.com");
    assertThat(mail.getValue().subject()).isEqualTo("Código para eliminar tu cuenta");
    assertThat(mail.getValue().text())
        .contains("123456")
        .contains("https://app.example.com/es/account/delete/confirm?token=link-token-value")
        .doesNotContain("{{");
    verify(auditLogService)
        .log(eq(AuditEventType.ACCOUNT_DELETION_REQUESTED), anyString(), eq(user.getId()), any());
  }

  @Test
  void requestIsCaseAndLanguageStrict() {
    userIsFoundByEmail();

    assertThatThrownBy(
            () -> service.request("panzhert@gmail.com", "eliminar mi cuenta", "es", null))
        .isInstanceOf(AccountDeletionConfirmationMismatchException.class);
    assertThatThrownBy(() -> service.request("panzhert@gmail.com", "DELETE MY ACCOUNT", "es", null))
        .isInstanceOf(AccountDeletionConfirmationMismatchException.class);
    assertThatThrownBy(
            () -> service.request("panzhert@gmail.com", "panzhert@gmail.com", "en", null))
        .isInstanceOf(AccountDeletionConfirmationMismatchException.class);
    verify(emailSender, never()).send(any());
  }

  @Test
  void requestNeedsAVerifiedEmail() {
    user.setEmailVerified(false);
    userIsFoundByEmail();

    assertThatThrownBy(() -> service.request("panzhert@gmail.com", "DELETE MY ACCOUNT", "en", null))
        .isInstanceOf(EmailNotVerifiedException.class);
    verify(challengeStore, never()).issue(any(), anyString(), any());
  }

  @Test
  void requestIsRejectedWhileAnotherRequestIsOpen() {
    userIsFoundByEmail();
    when(deletionRepository.existsByUserIdAndStatusIn(eq(user.getId()), any())).thenReturn(true);

    assertThatThrownBy(() -> service.request("panzhert@gmail.com", "DELETE MY ACCOUNT", "en", null))
        .isInstanceOf(AccountDeletionStateException.class);
  }

  @Test
  void resendWithoutAnActiveChallengeAsksToStartAgain() {
    userIsFoundByEmail();
    when(challengeStore.reissue(user.getId(), NOW)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.resend("panzhert@gmail.com"))
        .isInstanceOf(AccountDeletionNoActiveChallengeException.class);
  }

  @Test
  void wrongCodeIsAuditedAndReportsTheAttemptsLeft() {
    userIsFoundByEmail();
    when(challengeStore.verifyCode(user.getId(), "000000"))
        .thenReturn(new CodeCheck(true, false, 3, "es"));

    assertThatThrownBy(() -> service.confirmWithCode("panzhert@gmail.com", "000000", null))
        .isInstanceOfSatisfying(
            AccountDeletionCodeInvalidException.class,
            ex -> assertThat(ex.getAttemptsRemaining()).isEqualTo(3));
    verify(auditLogService)
        .log(eq(AuditEventType.ACCOUNT_DELETION_CODE_FAILED), anyString(), eq(user.getId()), any());
    verify(deletionRepository, never()).saveAndFlush(any());
  }

  @Test
  void codeWithoutAChallengeIsNoActiveChallenge() {
    userIsFoundByEmail();
    when(challengeStore.verifyCode(user.getId(), "123456")).thenReturn(CodeCheck.noChallenge());

    assertThatThrownBy(() -> service.confirmWithCode("panzhert@gmail.com", "123456", null))
        .isInstanceOf(AccountDeletionNoActiveChallengeException.class);
  }

  @Test
  void rightCodeStartsTheGraceClosesEverySessionAndSendsTheCancelLink() {
    userIsFoundByEmail();
    when(challengeStore.verifyCode(user.getId(), "123456"))
        .thenReturn(new CodeCheck(true, true, 4, "en"));

    AccountDeletionScheduledResponse response =
        service.confirmWithCode("panzhert@gmail.com", "123456", null);

    assertThat(response.status()).isEqualTo("DELETION_PENDING");
    assertThat(response.scheduledFor()).isEqualTo(NOW.plus(Duration.ofDays(14)));
    assertThat(response.gracePeriodDays()).isEqualTo(14);
    assertThat(user.getStatus()).isEqualTo(UserStatus.DELETION_PENDING);

    ArgumentCaptor<AccountDeletionRequest> saved =
        ArgumentCaptor.forClass(AccountDeletionRequest.class);
    verify(deletionRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getStatus()).isEqualTo(AccountDeletionStatus.DELETION_PENDING);
    assertThat(saved.getValue().getLocale()).isEqualTo("en");

    verify(sessionRepository).deactivateAllActiveByUserId(eq(user.getId()), any());
    verify(refreshTokenStoreService).revokeAllByUserId(user.getId());

    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(emailSender).send(mail.capture());
    assertThat(mail.getValue().subject()).isEqualTo("We received your deletion request");
    String cancelUrl =
        mail.getValue()
            .text()
            .lines()
            .filter(l -> l.contains("/en/account/delete/cancel?token="))
            .findFirst()
            .orElseThrow();
    String token = cancelUrl.substring(cancelUrl.indexOf("token=") + "token=".length()).trim();
    // Solo se guarda el HMAC del token de cancelación.
    assertThat(saved.getValue().getCancelTokenHash())
        .isEqualTo(hashService.hmacSha256("acctdel-cancel:" + token))
        .isNotEqualTo(token);
    assertThat(mail.getValue().text()).contains("2027-01-01 12:00 UTC");
  }

  @Test
  void invalidLinkNeverRevealsWhetherTheAccountExists() {
    when(challengeStore.consumeLink("nope")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.confirmWithLink("nope", null))
        .isInstanceOf(AccountDeletionLinkInvalidException.class);
  }

  @Test
  void cancelRestoresTheAccountAndBurnsTheToken() {
    String token = "cancel-token-value";
    AccountDeletionRequest deletion =
        AccountDeletionRequest.schedule(
            user.getId(),
            "es",
            NOW.minus(Duration.ofDays(1)),
            Duration.ofDays(14),
            hashService.hmacSha256("acctdel-cancel:" + token));
    user.setStatus(UserStatus.DELETION_PENDING);
    when(deletionRepository.findByCancelTokenHash(deletion.getCancelTokenHash()))
        .thenReturn(Optional.of(deletion));
    when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

    service.cancel(token, null);

    assertThat(deletion.getStatus()).isEqualTo(AccountDeletionStatus.CANCELLED);
    assertThat(deletion.getCancelTokenHash()).isNull();
    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(emailSender).send(mail.capture());
    assertThat(mail.getValue().subject()).isEqualTo("Cancelaste la eliminación de tu cuenta");
  }

  @Test
  void cancelAfterTheGraceIsAnInvalidLink() {
    String token = "late-token";
    AccountDeletionRequest deletion =
        AccountDeletionRequest.schedule(
            user.getId(),
            "es",
            NOW.minus(Duration.ofDays(15)),
            Duration.ofDays(14),
            hashService.hmacSha256("acctdel-cancel:" + token));
    when(deletionRepository.findByCancelTokenHash(deletion.getCancelTokenHash()))
        .thenReturn(Optional.of(deletion));

    assertThatThrownBy(() -> service.cancel(token, null))
        .isInstanceOf(AccountDeletionCancelLinkInvalidException.class);
    verify(emailSender, never()).send(any());
  }
}
