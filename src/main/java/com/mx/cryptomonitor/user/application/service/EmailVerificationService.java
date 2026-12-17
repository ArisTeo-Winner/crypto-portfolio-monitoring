package com.mx.cryptomonitor.user.application.service;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.user.api.events.EmailVerifiedEvent;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.domain.exception.EmailVerificationCodeInvalidException;
import com.mx.cryptomonitor.user.domain.exception.EmailVerificationLinkInvalidException;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Verificación de correo con código de 6 dígitos (ADR-0057 D2.1). El código nace aquí, nunca en un
 * evento: se genera al escuchar {@code UserRegisteredEvent} o al pedir reenvío.
 */
@Service
public class EmailVerificationService {

  private final UserRepository userRepository;
  private final EmailVerificationCodeStore codeStore;
  private final EmailVerificationEmailRenderer renderer;
  private final SecureEmailSender emailSender;
  private final AuditLogService auditLogService;
  private final ApplicationEventPublisher eventPublisher;
  private final String frontendBaseUrl;

  public EmailVerificationService(
      UserRepository userRepository,
      EmailVerificationCodeStore codeStore,
      EmailVerificationEmailRenderer renderer,
      SecureEmailSender emailSender,
      AuditLogService auditLogService,
      ApplicationEventPublisher eventPublisher,
      @Value("${app.frontend-base-url}") String frontendBaseUrl) {
    this.userRepository = userRepository;
    this.codeStore = codeStore;
    this.renderer = renderer;
    this.emailSender = emailSender;
    this.auditLogService = auditLogService;
    this.eventPublisher = eventPublisher;
    String base = frontendBaseUrl == null ? "" : frontendBaseUrl.trim();
    this.frontendBaseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
  }

  /** Emite y envía un código si la cuenta existe, está activa y aún no verifica su correo. */
  public void issueAndSend(UUID userId, String locale) {
    userRepository
        .findById(userId)
        .filter(User::isActive)
        .filter(user -> !user.isEmailVerified())
        .ifPresent(
            user -> {
              EmailVerificationCodeStore.Issued issued = codeStore.issue(user.getId());
              emailSender.send(
                  renderer.render(
                      user.getEmail(),
                      user.getFirstName(),
                      issued.code(),
                      frontendBaseUrl
                          + "/"
                          + locale
                          + "/verify-email?token="
                          + issued.linkToken(),
                      locale,
                      codeStore.ttl().toMinutes()));
            });
  }

  public void resend(String email, String locale) {
    issueAndSend(requireUser(email).getId(), locale);
  }

  @Transactional
  public void verify(String email, String code, HttpServletRequest request) {
    User user = requireUser(email);
    if (user.isEmailVerified()) {
      return;
    }
    if (!codeStore.verify(user.getId(), code)) {
      auditLogService.log(
          AuditEventType.EMAIL_VERIFICATION_FAILED,
          "Invalid or expired email verification code",
          user.getId(),
          request);
      throw new EmailVerificationCodeInvalidException();
    }
    markVerified(user, "Email verified with code", request);
  }

  /**
   * Verificación por el botón del correo (público, sin sesión). Solo verifica: no inicia sesión,
   * para que quien tenga acceso al buzón no entre a la cuenta.
   */
  @Transactional
  public void verifyLink(String linkToken, HttpServletRequest request) {
    Optional<User> user = codeStore.consumeLink(linkToken).flatMap(userRepository::findById);
    if (user.isEmpty() || !user.get().isActive()) {
      throw new EmailVerificationLinkInvalidException();
    }
    if (!user.get().isEmailVerified()) {
      markVerified(user.get(), "Email verified with link", request);
    }
  }

  private void markVerified(User user, String detail, HttpServletRequest request) {
    user.setEmailVerified(true);
    user.setUpdatedAt(LocalDateTime.now());
    userRepository.save(user);
    auditLogService.log(AuditEventType.EMAIL_VERIFIED, detail, user.getId(), request);
    eventPublisher.publishEvent(
        EmailVerifiedEvent.of(
            user.getId(),
            ClientContextSummary.resolveLocale(
                null, request == null ? null : request.getHeader("Accept-Language"))));
  }

  private User requireUser(String email) {
    String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    return userRepository
        .findByEmailIgnoreCase(normalized)
        .orElseThrow(() -> new IllegalArgumentException("User not found"));
  }
}
