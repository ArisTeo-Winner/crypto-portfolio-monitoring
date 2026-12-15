package com.mx.cryptomonitor.user.application.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.domain.exception.PasswordResetTokenInvalidException;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.SessionRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Recuperación de contraseña por correo (ADR-0055).
 *
 * <p>La solicitud nunca revela si el correo existe: la respuesta es la misma y el correo sale en
 * segundo plano. Una cuenta creada con Google (sin contraseña) también recibe el enlace y, al
 * usarlo, queda con contraseña además de Google.
 *
 * <p>Al canjear el token se cierran todas las sesiones: quien tuviera la contraseña anterior pierde
 * el acceso.
 */
@Service
public class PasswordRecoveryService {

  static final String DEFAULT_LOCALE = "es";
  private static final Set<String> SUPPORTED_LOCALES = Set.of("es", "en");

  private final UserRepository userRepository;
  private final SessionRepository sessionRepository;
  private final PasswordResetTokenStore tokenStore;
  private final PasswordResetEmailRenderer emailRenderer;
  private final SecureEmailSender emailSender;
  private final RefreshTokenStoreService refreshTokenStoreService;
  private final PasswordEncoder passwordEncoder;
  private final AuditLogService auditLogService;
  private final String frontendBaseUrl;

  public PasswordRecoveryService(
      UserRepository userRepository,
      SessionRepository sessionRepository,
      PasswordResetTokenStore tokenStore,
      PasswordResetEmailRenderer emailRenderer,
      SecureEmailSender emailSender,
      RefreshTokenStoreService refreshTokenStoreService,
      PasswordEncoder passwordEncoder,
      AuditLogService auditLogService,
      @Value("${app.frontend-base-url}") String frontendBaseUrl) {
    this.userRepository = userRepository;
    this.sessionRepository = sessionRepository;
    this.tokenStore = tokenStore;
    this.emailRenderer = emailRenderer;
    this.emailSender = emailSender;
    this.refreshTokenStoreService = refreshTokenStoreService;
    this.passwordEncoder = passwordEncoder;
    this.auditLogService = auditLogService;
    this.frontendBaseUrl = stripTrailingSlash(frontendBaseUrl);
  }

  // No readOnly: la auditoría durable escribe en el outbox dentro de esta transacción (ADR-0039).
  @Transactional
  public void requestReset(String email, String locale, HttpServletRequest request) {
    Optional<User> user =
        userRepository.findByEmailIgnoreCase(email.trim().toLowerCase(Locale.ROOT));
    if (user.isEmpty() || !user.get().isActive()) {
      return;
    }
    User account = user.get();
    String resolvedLocale = resolveLocale(locale);
    String rawToken = tokenStore.issue(account.getId());
    emailSender.send(
        emailRenderer.render(
            account.getEmail(),
            account.getFirstName(),
            resetLink(resolvedLocale, rawToken),
            resolvedLocale,
            tokenStore.ttl().toMinutes()));
    auditLogService.log(
        AuditEventType.PASSWORD_RESET_REQUESTED,
        "Password reset link issued",
        account.getId(),
        request);
  }

  @Transactional
  public void resetPassword(String rawToken, String newPassword, HttpServletRequest request) {
    UUID userId;
    try {
      userId = tokenStore.consume(rawToken).orElseThrow(PasswordResetTokenInvalidException::new);
    } catch (PasswordResetTokenInvalidException ex) {
      auditLogService.log(
          AuditEventType.PASSWORD_RESET_FAILED, "Invalid or expired reset token", null, request);
      throw ex;
    }

    User user = userRepository.findById(userId).filter(User::isActive).orElse(null);
    if (user == null) {
      auditLogService.log(
          AuditEventType.PASSWORD_RESET_FAILED, "Reset token for missing account", userId, request);
      throw new PasswordResetTokenInvalidException();
    }

    user.setPasswordHash(passwordEncoder.encode(newPassword));
    user.setUpdatedAt(LocalDateTime.now());
    userRepository.save(user);
    refreshTokenStoreService.revokeAllByUserId(userId);
    sessionRepository.deactivateAllActiveByUserId(userId, OffsetDateTime.now());
    auditLogService.log(
        AuditEventType.PASSWORD_RESET_SUCCESS,
        "Password reset; all sessions closed",
        userId,
        request);
  }

  private String resetLink(String locale, String rawToken) {
    return frontendBaseUrl
        + "/"
        + locale
        + "/reset-password?token="
        + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
  }

  private static String resolveLocale(String locale) {
    if (locale == null) {
      return DEFAULT_LOCALE;
    }
    String normalized = locale.trim().toLowerCase(Locale.ROOT);
    return SUPPORTED_LOCALES.contains(normalized) ? normalized : DEFAULT_LOCALE;
  }

  private static String stripTrailingSlash(String url) {
    String value = url == null ? "" : url.trim();
    return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
  }
}
