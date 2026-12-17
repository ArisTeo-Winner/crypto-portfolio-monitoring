package com.mx.cryptomonitor.user.infrastructure.inbound.event;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.user.api.events.EmailVerifiedEvent;
import com.mx.cryptomonitor.user.api.events.PasswordChangedEvent;
import com.mx.cryptomonitor.user.api.events.UserRegisteredEvent;
import com.mx.cryptomonitor.user.application.service.EmailVerificationService;
import com.mx.cryptomonitor.user.application.service.SecurityNotificationService;

import lombok.RequiredArgsConstructor;

/**
 * Escucha por el outbox los hechos de cuenta (ADR-0057). Corre después del commit y en otro hilo;
 * si el envío falla, Modulith lo reintenta al reiniciar. Reintentar es seguro: el evento no lleva
 * secretos y un código nuevo reemplaza al anterior.
 */
@Component
@RequiredArgsConstructor
public class UserSecurityEventsListener {

  private final EmailVerificationService emailVerificationService;
  private final SecurityNotificationService securityNotificationService;

  @ApplicationModuleListener
  public void on(UserRegisteredEvent event) {
    if (event.emailVerificationRequired()) {
      emailVerificationService.issueAndSend(event.userId(), event.locale());
    }
  }

  @ApplicationModuleListener
  public void on(EmailVerifiedEvent event) {
    securityNotificationService.notifyEmailVerified(event);
  }

  @ApplicationModuleListener
  public void on(PasswordChangedEvent event) {
    securityNotificationService.notifyPasswordChanged(event);
  }
}
