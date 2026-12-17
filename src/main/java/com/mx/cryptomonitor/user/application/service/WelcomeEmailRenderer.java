package com.mx.cryptomonitor.user.application.service;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

/** Bienvenida definitiva tras verificar el correo, en es/en (ADR-0057 D2.1b). */
@Component
public class WelcomeEmailRenderer {

  public SecureEmail render(String toEmail, String firstName, String locale, String dashboardUrl) {
    boolean english = "en".equals(locale);
    String plainName = firstName == null || firstName.isBlank() ? "" : firstName.trim();
    String greeting =
        english
            ? (plainName.isEmpty() ? "Welcome!" : "Welcome, " + plainName + "!")
            : (plainName.isEmpty() ? "¡Te damos la bienvenida!" : "¡Hola, " + plainName + "!");
    String subject = english ? "Your account is ready" : "Tu cuenta está lista";
    String body =
        english
            ? "Your email is verified and your account is active. You now have access to every"
                + " feature."
            : "Tu correo quedó verificado y tu cuenta está activa. Ya tienes acceso a todas las"
                + " funciones.";
    String cta = english ? "Go to my portfolio" : "Ir a mi portafolio";

    String html =
        "<h1>"
            + HtmlUtils.htmlEscape(greeting)
            + "</h1><p>"
            + body
            + "</p><p><a href=\""
            + HtmlUtils.htmlEscape(dashboardUrl)
            + "\" style=\"display:inline-block;padding:12px 24px;background:#2563eb;color:#fff;"
            + "text-decoration:none;border-radius:6px\">"
            + cta
            + "</a></p>";
    String text = greeting + "\n\n" + body + "\n\n" + cta + ": " + dashboardUrl + "\n";
    return new SecureEmail(toEmail, subject, html, text);
  }
}
