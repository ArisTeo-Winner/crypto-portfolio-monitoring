package com.mx.cryptomonitor.user.application.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionChallengeResponse;
import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionScheduledResponse;
import com.mx.cryptomonitor.user.application.port.in.CancelAccountDeletionUseCase;
import com.mx.cryptomonitor.user.application.port.in.ConfirmAccountDeletionUseCase;
import com.mx.cryptomonitor.user.application.port.in.RequestAccountDeletionUseCase;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore.Challenge;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore.CodeCheck;
import com.mx.cryptomonitor.user.application.port.out.AccountDeletionChallengeStore.Issued;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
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

import jakarta.servlet.http.HttpServletRequest;

/**
 * Pedir, confirmar y cancelar la eliminación de cuenta (ADR-0058 F1). Orquesta; las transiciones
 * viven en {@link AccountDeletionRequest}. El borrado al vencer la gracia es de F2.
 *
 * <p>C1 y C2 llevan secretos y salen por {@link SecureEmailSender}, nunca por eventos (ADR-0057
 * R1). Redis y el correo se tocan después del commit: si la base revierte, nada queda a medias.
 */
@Service
public class AccountDeletionService
    implements RequestAccountDeletionUseCase,
        ConfirmAccountDeletionUseCase,
        CancelAccountDeletionUseCase {

  static final Map<String, String> CONFIRMATION_PHRASES =
      Map.of("es", "ELIMINAR MI CUENTA", "en", "DELETE MY ACCOUNT");
  private static final Set<AccountDeletionStatus> OPEN =
      EnumSet.of(AccountDeletionStatus.DELETION_PENDING, AccountDeletionStatus.ERASING);
  private static final int CANCEL_TOKEN_BYTES = 32;

  private final UserRepository userRepository;
  private final AccountDeletionRequestRepository deletionRepository;
  private final AccountDeletionChallengeStore challengeStore;
  private final AccountDeletionEmailRenderer renderer;
  private final SecureEmailSender emailSender;
  private final SessionRepository sessionRepository;
  private final RefreshTokenStoreService refreshTokenStoreService;
  private final RefreshTokenHashService hashService;
  private final AuditLogService auditLogService;
  private final Clock clock;
  private final Duration gracePeriod;
  private final String frontendBaseUrl;
  private final SecureRandom secureRandom = new SecureRandom();

  public AccountDeletionService(
      UserRepository userRepository,
      AccountDeletionRequestRepository deletionRepository,
      AccountDeletionChallengeStore challengeStore,
      AccountDeletionEmailRenderer renderer,
      SecureEmailSender emailSender,
      SessionRepository sessionRepository,
      RefreshTokenStoreService refreshTokenStoreService,
      RefreshTokenHashService hashService,
      AuditLogService auditLogService,
      Clock clock,
      @Value("${account.deletion.grace-period:P14D}") Duration gracePeriod,
      @Value("${app.frontend-base-url}") String frontendBaseUrl) {
    this.userRepository = userRepository;
    this.deletionRepository = deletionRepository;
    this.challengeStore = challengeStore;
    this.renderer = renderer;
    this.emailSender = emailSender;
    this.sessionRepository = sessionRepository;
    this.refreshTokenStoreService = refreshTokenStoreService;
    this.hashService = hashService;
    this.auditLogService = auditLogService;
    this.clock = clock;
    this.gracePeriod = gracePeriod;
    String base = frontendBaseUrl == null ? "" : frontendBaseUrl.trim();
    this.frontendBaseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
  }

  @Override
  public AccountDeletionChallengeResponse request(
      String email, String confirmation, String locale, HttpServletRequest request) {
    User user = requireActiveUser(email);
    String expected = CONFIRMATION_PHRASES.get(locale);
    if (expected == null || !expected.equals(confirmation)) {
      throw new AccountDeletionConfirmationMismatchException();
    }
    if (!user.isEmailVerified()) {
      throw new EmailNotVerifiedException();
    }
    if (deletionRepository.existsByUserIdAndStatusIn(user.getId(), OPEN)) {
      throw new AccountDeletionStateException("A deletion request is already in progress");
    }
    Instant now = clock.instant();
    Issued issued = challengeStore.issue(user.getId(), locale, now);
    sendCode(user, issued);
    auditLogService.log(
        AuditEventType.ACCOUNT_DELETION_REQUESTED,
        "Account deletion code sent",
        user.getId(),
        request);
    return toResponse(user, issued.challenge(), now);
  }

  @Override
  public Optional<AccountDeletionChallengeResponse> currentChallenge(String email) {
    User user = requireActiveUser(email);
    Instant now = clock.instant();
    return challengeStore.find(user.getId(), now).map(c -> toResponse(user, c, now));
  }

  @Override
  public AccountDeletionChallengeResponse resend(String email) {
    User user = requireActiveUser(email);
    Instant now = clock.instant();
    Issued issued =
        challengeStore
            .reissue(user.getId(), now)
            .orElseThrow(AccountDeletionNoActiveChallengeException::new);
    sendCode(user, issued);
    return toResponse(user, issued.challenge(), now);
  }

  @Override
  @Transactional
  public AccountDeletionScheduledResponse confirmWithCode(
      String email, String code, HttpServletRequest request) {
    User user = requireActiveUser(email);
    CodeCheck check = challengeStore.verifyCode(user.getId(), code);
    if (!check.challengeFound()) {
      throw new AccountDeletionNoActiveChallengeException();
    }
    if (!check.matched()) {
      auditLogService.log(
          AuditEventType.ACCOUNT_DELETION_CODE_FAILED,
          "Invalid account deletion code",
          user.getId(),
          request);
      throw new AccountDeletionCodeInvalidException(check.attemptsRemaining());
    }
    return schedule(user, check.locale(), "code", request);
  }

  @Override
  @Transactional
  public AccountDeletionScheduledResponse confirmWithLink(
      String linkToken, HttpServletRequest request) {
    AccountDeletionChallengeStore.Redeemed redeemed =
        challengeStore.consumeLink(linkToken).orElseThrow(AccountDeletionLinkInvalidException::new);
    User user =
        userRepository
            .findById(redeemed.userId())
            .filter(u -> u.getStatus() == UserStatus.ACTIVE)
            .orElseThrow(AccountDeletionLinkInvalidException::new);
    return schedule(user, redeemed.locale(), "link", request);
  }

  @Override
  @Transactional
  public void cancel(String cancelToken, HttpServletRequest request) {
    if (cancelToken == null || cancelToken.isBlank()) {
      throw new AccountDeletionCancelLinkInvalidException();
    }
    Instant now = clock.instant();
    String hash = cancelTokenHash(cancelToken.trim());
    AccountDeletionRequest deletion =
        deletionRepository
            .findByCancelTokenHash(hash)
            .filter(d -> constantTimeEquals(d.getCancelTokenHash(), hash))
            .filter(d -> d.isCancellable(now))
            .orElseThrow(AccountDeletionCancelLinkInvalidException::new);
    deletion.cancel(now);
    deletionRepository.save(deletion);

    User user = userRepository.findById(deletion.getUserId()).orElseThrow();
    user.setStatus(UserStatus.ACTIVE);
    user.setUpdatedAt(LocalDateTime.now(clock));
    userRepository.save(user);

    auditLogService.log(
        AuditEventType.ACCOUNT_DELETION_CANCELLED,
        "Account deletion cancelled with link",
        user.getId(),
        request);
    String to = user.getEmail();
    String locale = deletion.getLocale();
    AfterCommit.run(() -> emailSender.send(renderer.cancelled(to, locale)));
  }

  private AccountDeletionScheduledResponse schedule(
      User user, String locale, String channel, HttpServletRequest request) {
    if (deletionRepository.existsByUserIdAndStatusIn(user.getId(), OPEN)) {
      throw new AccountDeletionStateException("A deletion request is already in progress");
    }
    Instant now = clock.instant();
    String cancelToken = newToken();
    AccountDeletionRequest deletion =
        AccountDeletionRequest.schedule(
            user.getId(), normalizeLocale(locale), now, gracePeriod, cancelTokenHash(cancelToken));
    try {
      deletionRepository.saveAndFlush(deletion);
    } catch (DataIntegrityViolationException ex) {
      // Dos confirmaciones simultáneas: el índice único de solicitudes abiertas deja pasar una.
      throw new AccountDeletionStateException("A deletion request is already in progress");
    }

    user.setStatus(UserStatus.DELETION_PENDING);
    user.setUpdatedAt(LocalDateTime.now(clock));
    userRepository.save(user);
    sessionRepository.deactivateAllActiveByUserId(user.getId(), OffsetDateTime.now(clock));
    auditLogService.log(
        AuditEventType.ACCOUNT_DELETION_CONFIRMED,
        "Account deletion confirmed with " + channel,
        user.getId(),
        request);

    UUID userId = user.getId();
    String to = user.getEmail();
    String timezone = user.getTimezone();
    String emailLocale = deletion.getLocale();
    Instant scheduledFor = deletion.getScheduledFor();
    String cancelUrl =
        frontendBaseUrl + "/" + emailLocale + "/account/delete/cancel?token=" + cancelToken;
    AfterCommit.run(
        () -> {
          refreshTokenStoreService.revokeAllByUserId(userId);
          emailSender.send(renderer.scheduled(to, emailLocale, scheduledFor, timezone, cancelUrl));
        });
    return new AccountDeletionScheduledResponse(
        AccountDeletionStatus.DELETION_PENDING.name(), scheduledFor, gracePeriod.toDays());
  }

  private void sendCode(User user, Issued issued) {
    String locale = issued.challenge().locale();
    emailSender.send(
        renderer.code(
            user.getEmail(),
            locale,
            issued.code(),
            frontendBaseUrl + "/" + locale + "/account/delete/confirm?token=" + issued.linkToken(),
            challengeStore.ttl().toMinutes()));
  }

  private AccountDeletionChallengeResponse toResponse(User user, Challenge challenge, Instant now) {
    return new AccountDeletionChallengeResponse(
        AccountDeletionChallengeResponse.CHALLENGE_SENT,
        maskEmail(user.getEmail()),
        secondsUntil(now, challenge.expiresAt()),
        challenge.resendsRemaining() == 0 ? 0 : secondsUntil(now, challenge.resendAvailableAt()),
        challenge.resendsRemaining());
  }

  private User requireActiveUser(String email) {
    String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    User user =
        userRepository
            .findByEmailIgnoreCase(normalized)
            .orElseThrow(() -> new IllegalArgumentException("User not found"));
    if (user.getStatus() != UserStatus.ACTIVE) {
      throw new AccountDeletionStateException("Account is not active");
    }
    return user;
  }

  /** Primer carácter y últimos 2 del usuario, más el dominio: {@code p***rt@gmail.com}. */
  static String maskEmail(String email) {
    if (email == null) {
      return "";
    }
    int at = email.indexOf('@');
    if (at <= 0) {
      return "***";
    }
    String local = email.substring(0, at);
    String domain = email.substring(at);
    if (local.length() <= 3) {
      return local.charAt(0) + "***" + domain;
    }
    return local.charAt(0) + "***" + local.substring(local.length() - 2) + domain;
  }

  private static long secondsUntil(Instant now, Instant later) {
    return Math.max(0, Duration.between(now, later).toSeconds());
  }

  private static String normalizeLocale(String locale) {
    return "en".equals(locale) ? "en" : "es";
  }

  private String newToken() {
    byte[] bytes = new byte[CANCEL_TOKEN_BYTES];
    secureRandom.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private String cancelTokenHash(String token) {
    return hashService.hmacSha256("acctdel-cancel:" + token);
  }

  private static boolean constantTimeEquals(String a, String b) {
    return a != null
        && MessageDigest.isEqual(
            a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }
}
