package com.mx.cryptomonitor.user.application.service;

import java.util.Map;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.application.port.out.EmailTemplate;
import com.mx.cryptomonitor.shared.application.port.out.EmailTemplateRenderer;
import com.mx.cryptomonitor.shared.application.port.out.EmailTemplateRenderer.RenderedEmail;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

/**
 * Bienvenida definitiva tras verificar el correo, en es/en (ADR-0057 D2.1b). El diseño vive en
 * {@code email-templates/emails/welcome.tsx} (ADR-0059); aquí solo se arman las variables.
 */
@Component
public class WelcomeEmailRenderer {

  private final EmailTemplateRenderer templates;

  public WelcomeEmailRenderer(EmailTemplateRenderer templates) {
    this.templates = templates;
  }

  public SecureEmail render(String toEmail, String firstName, String locale, String dashboardUrl) {
    String name = firstName == null ? "" : firstName.strip();
    RenderedEmail email =
        templates.render(
            EmailTemplate.WELCOME, locale, Map.of("firstName", name, "dashboardUrl", dashboardUrl));
    return new SecureEmail(toEmail, email.subject(), email.html(), email.text());
  }
}
