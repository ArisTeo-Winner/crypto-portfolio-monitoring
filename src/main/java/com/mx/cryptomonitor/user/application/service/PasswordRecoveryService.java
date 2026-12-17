package com.mx.cryptomonitor.user.application.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import com.mx.cryptomonitor.user.api.events.PasswordChangedEvent;
import com.mx.cryptomonitor.user.api.events.PasswordResetRequestedEvent;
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
 * <p>La solicitud nunca revela si el correo existe, ni por la respuesta ni por el tiempo: en el
 * hilo de la petición solo se captura el contexto y se encola una tarea; buscar la cuenta, emitir
 * el token, armar el correo y auditar ocurren en esa tarea, exista o no el correo. Una cuenta
 * creada con Google (sin contraseña) también recibe el enlace y, al usarlo, queda con contraseña
 * además de Google.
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
  private final Executor executor;
  private final TransactionOperations transactions;
  private final ApplicationEventPublisher eventPublisher;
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
      @Qualifier("passwordResetRequestExecutor") Executor executor,
      TransactionOperations transactions,
      ApplicationEventPublisher eventPublisher,
      @Value("${app.frontend-base-url}") String frontendBaseUrl) {
    this.userRepository = userRepository;
    this.sessionRepository = sessionRepository;
    this.tokenStore = tokenStore;
    this.emailRenderer = emailRenderer;
    this.emailSender = emailSender;
    this.refreshTokenStoreService = refreshTokenStoreService;
    this.passwordEncoder = passwordEncoder;
    this.auditLogService = auditLogService;
    this.executor = executor;
    this.transactions = transactions;
    this.eventPublisher = eventPublisher;
    this.frontendBaseUrl = stripTrailingSlash(frontendBaseUrl);
  }

  /**
   * Encola la solicitud y regresa de inmediato. Si la cola del executor está llena, la tarea se
   * descarta igual para un correo existente que para uno inexistente: el usuario puede volver a
   * pedirlo.
   */
  public void requestReset(String email, String locale, HttpServletRequest request) {
    String ipAddress = auditLogService.extractClientIp(request);
    String userAgent =
        request != null ? Optional.ofNullable(request.getHeader("User-Agent")).orElse("") : "";
    Map<String, String> mdc = MDC.getCopyOfContextMap();
    executor.execute(
        () -> {
          if (mdc != null) {
            MDC.setContextMap(mdc);
          }
          try {
            // La auditoría durable escribe en el outbox dentro de esta transacción (ADR-0039).
            transactions.executeWithoutResult(
                status -> processResetRequest(email, locale, ipAddress, userAgent));
          } finally {
            MDC.clear();
          }
        });
  }

  private void processResetRequest(
      String email, String locale, String ipAddress, String userAgent) {
    Optional<User> user =
        userRepository.findByEmailIgnoreCase(email.trim().toLowerCase(Locale.ROOT));
    if (user.isEmpty() || !user.get().isActive()) {
      return;
    }
    User account = user.get();
    String resolvedLocale = resolveLocale(locale);
    Optional<String> issued = tokenStore.issue(account.getId());
    if (issued.isEmpty()) {
      eventPublisher.publishEvent(
          PasswordResetRequestedEvent.of(
              account.getId(),
              resolvedLocale,
              PasswordResetRequestedEvent.Outcome.LIMIT_REACHED,
              ClientContextSummary.maskIp(ipAddress)));
      return;
    }
    String rawToken = issued.get();
    // Síncrono dentro de esta tarea: una segunda tarea compartiría la cola y podría descartarse.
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
        ipAddress,
        userAgent);
    eventPublisher.publishEvent(
        PasswordResetRequestedEvent.of(
            account.getId(),
            resolvedLocale,
            PasswordResetRequestedEvent.Outcome.LINK_SENT,
            ClientContextSummary.maskIp(ipAddress)));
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
    int sessionsClosed =
        sessionRepository.deactivateAllActiveByUserId(userId, OffsetDateTime.now());
    auditLogService.log(
        AuditEventType.PASSWORD_RESET_SUCCESS,
        "Password reset; all sessions closed",
        userId,
        request);
    eventPublisher.publishEvent(
        PasswordChangedEvent.of(
            userId,
            ClientContextSummary.resolveLocale(
                null, request == null ? null : request.getHeader("Accept-Language")),
            PasswordChangedEvent.ChangeMethod.RESET_LINK,
            sessionsClosed,
            ClientContextSummary.maskIp(auditLogService.extractClientIp(request)),
            ClientContextSummary.summarizeUserAgent(
                request == null ? null : request.getHeader("User-Agent"))));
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
