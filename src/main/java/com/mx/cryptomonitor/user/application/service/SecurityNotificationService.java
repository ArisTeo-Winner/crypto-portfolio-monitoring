package com.mx.cryptomonitor.user.application.service;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.user.api.events.EmailVerifiedEvent;
import com.mx.cryptomonitor.user.api.events.PasswordChangedEvent;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/**
 * Correos de seguridad de cuenta que dispara un evento (ADR-0057 D3). Mientras no exista el módulo
 * {@code notification} (ADR-0056), los envía {@code user} con su propio {@link SecureEmailSender}.
 */
@Service
public class SecurityNotificationService {

  // El outbox entrega al menos una vez: esta marca evita una segunda bienvenida si se reintenta.
  private static final String WELCOME_SENT_PREFIX = "notify:welcome:";
  private static final Duration WELCOME_SENT_TTL = Duration.ofDays(30);

  private final UserRepository userRepository;
  private final PasswordChangedEmailRenderer passwordChangedRenderer;
  private final WelcomeEmailRenderer welcomeRenderer;
  private final SecureEmailSender emailSender;
  private final StringRedisTemplate redisTemplate;
  private final String frontendBaseUrl;

  public SecurityNotificationService(
      UserRepository userRepository,
      PasswordChangedEmailRenderer passwordChangedRenderer,
      WelcomeEmailRenderer welcomeRenderer,
      SecureEmailSender emailSender,
      StringRedisTemplate redisTemplate,
      @Value("${app.frontend-base-url}") String frontendBaseUrl) {
    this.userRepository = userRepository;
    this.passwordChangedRenderer = passwordChangedRenderer;
    this.welcomeRenderer = welcomeRenderer;
    this.emailSender = emailSender;
    this.redisTemplate = redisTemplate;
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

  public void notifyEmailVerified(EmailVerifiedEvent event) {
    userRepository
        .findById(event.userId())
        .filter(user -> user.isActive() && user.isEmailVerified())
        .ifPresent(
            user -> {
              Boolean first =
                  redisTemplate
                      .opsForValue()
                      .setIfAbsent(WELCOME_SENT_PREFIX + user.getId(), "1", WELCOME_SENT_TTL);
              if (!Boolean.TRUE.equals(first)) {
                return;
              }
              try {
                emailSender.send(
                    welcomeRenderer.render(
                        user.getEmail(),
                        user.getFirstName(),
                        event.locale(),
                        frontendBaseUrl + "/" + event.locale() + "/dashboard"));
              } catch (RuntimeException ex) {
                // Se libera la marca para que el reintento del outbox sí envíe.
                redisTemplate.delete(WELCOME_SENT_PREFIX + user.getId());
                throw ex;
              }
            });
  }
}
