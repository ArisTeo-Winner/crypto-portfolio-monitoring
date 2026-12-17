package com.mx.cryptomonitor.user.application.service;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

/**
 * Verificación de correo, en es/en (ADR-0057 D2.1): código de 6 dígitos y botón con enlace de un
 * solo uso que vale lo mismo, por si se abre en otro dispositivo.
 */
@Component
public class EmailVerificationEmailRenderer {

  public SecureEmail render(
      String toEmail,
      String firstName,
      String code,
      String verifyUrl,
      String locale,
      long expiresInMinutes) {
    boolean english = "en".equals(locale);
    String plainName = firstName == null || firstName.isBlank() ? "" : firstName.trim();
    String greeting =
        english
            ? (plainName.isEmpty() ? "Welcome," : "Welcome " + plainName + ",")
            : (plainName.isEmpty() ? "Te damos la bienvenida," : "Hola " + plainName + ",");
    // Sin el código en el asunto: SecureEmail.toString muestra el asunto y la vista previa del
    // celular también.
    String subject = english ? "Verify your email" : "Verifica tu correo";
    String intro =
        english
            ? "Enter this code in the app to verify your email. It expires in "
                + expiresInMinutes
                + " minutes:"
            : "Escribe este código en la app para verificar tu correo. Vence en "
                + expiresInMinutes
                + " minutos:";
    String or = english ? "Or verify with one click:" : "O verifica con un clic:";
    String button = english ? "Verify my email" : "Verificar mi correo";
    String ignore =
        english
            ? "If you didn't create an account, ignore this email. Never share this code."
            : "Si no creaste una cuenta, ignora este correo. Nunca compartas este código.";

    String html =
        "<p>"
            + HtmlUtils.htmlEscape(greeting)
            + "</p><p>"
            + intro
            + "</p><p style=\"font-size:24px;letter-spacing:4px\"><strong>"
            + code
            + "</strong></p><p>"
            + or
            + "</p><p><a href=\""
            + HtmlUtils.htmlEscape(verifyUrl)
            + "\" style=\"display:inline-block;padding:12px 24px;background:#2563eb;color:#fff;"
            + "text-decoration:none;border-radius:6px\">"
            + button
            + "</a></p><p>"
            + ignore
            + "</p>";
    String text =
        greeting
            + "\n\n"
            + intro
            + "\n"
            + code
            + "\n\n"
            + or
            + "\n"
            + verifyUrl
            + "\n\n"
            + ignore
            + "\n";
    return new SecureEmail(toEmail, subject, html, text);
  }
}
