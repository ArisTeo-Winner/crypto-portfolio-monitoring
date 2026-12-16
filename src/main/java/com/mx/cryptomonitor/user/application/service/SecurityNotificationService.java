package com.mx.cryptomonitor.user.application.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.user.api.events.PasswordChangedEvent;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/**
 * Correos de seguridad de cuenta que dispara un evento (ADR-0057 D3). Mientras no exista el módulo
 * {@code notification} (ADR-0056), los envía {@code user} con su propio {@link SecureEmailSender}.
 */
@Service
public class SecurityNotificationService {

  private final UserRepository userRepository;
  private final PasswordChangedEmailRenderer passwordChangedRenderer;
  private final SecureEmailSender emailSender;
  private final String frontendBaseUrl;

  public SecurityNotificationService(
      UserRepository userRepository,
      PasswordChangedEmailRenderer passwordChangedRenderer,
      SecureEmailSender emailSender,
      @Value("${app.frontend-base-url}") String frontendBaseUrl) {
    this.userRepository = userRepository;
    this.passwordChangedRenderer = passwordChangedRenderer;
    this.emailSender = emailSender;
    String base = frontendBaseUrl == null ? "" : frontendBaseUrl.trim();
    this.frontendBaseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
  }

  public void notifyPasswordChanged(PasswordChangedEvent event) {
    userRepository
        .findById(event.userId())
        .ifPresent(
            user ->
                emailSender.send(
                    passwordChangedRenderer.render(
                        user.getEmail(),
                        user.getFirstName(),
                        user.getId(),
                        event.occurredAt(),
                        user.getTimezone(),
                        event.locale(),
                        event.userAgentSummary(),
                        event.clientIpMasked(),
                        frontendBaseUrl + "/" + event.locale() + "/forgot-password")));
  }
}
