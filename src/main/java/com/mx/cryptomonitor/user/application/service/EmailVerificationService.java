package com.mx.cryptomonitor.user.application.service;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.user.api.events.EmailVerifiedEvent;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.domain.exception.EmailVerificationCodeInvalidException;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/**
 * Verificación de correo con código de 6 dígitos (ADR-0057 D2.1). El código nace aquí, nunca en un
 * evento: se genera al escuchar {@code UserRegisteredEvent} o al pedir reenvío.
 */
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

  private final UserRepository userRepository;
  private final EmailVerificationCodeStore codeStore;
  private final EmailVerificationEmailRenderer renderer;
  private final SecureEmailSender emailSender;
  private final AuditLogService auditLogService;
  private final ApplicationEventPublisher eventPublisher;

  /** Emite y envía un código si la cuenta existe, está activa y aún no verifica su correo. */
  public void issueAndSend(UUID userId, String locale) {
    userRepository
        .findById(userId)
        .filter(User::isActive)
        .filter(user -> !user.isEmailVerified())
        .ifPresent(
            user ->
                emailSender.send(
                    renderer.render(
                        user.getEmail(),
                        user.getFirstName(),
                        codeStore.issue(user.getId()),
                        locale,
                        codeStore.ttl().toMinutes())));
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
    user.setEmailVerified(true);
    user.setUpdatedAt(LocalDateTime.now());
    userRepository.save(user);
    auditLogService.log(AuditEventType.EMAIL_VERIFIED, "Email verified", user.getId(), request);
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
