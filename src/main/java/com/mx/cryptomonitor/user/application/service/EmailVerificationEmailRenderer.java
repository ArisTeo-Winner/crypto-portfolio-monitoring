package com.mx.cryptomonitor.user.application.service;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

/** Bienvenida con el código de verificación de 6 dígitos, en es/en (ADR-0057 D2.1). */
@Component
public class EmailVerificationEmailRenderer {

  public SecureEmail render(
      String toEmail, String firstName, String code, String locale, long expiresInMinutes) {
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
            + ignore
            + "</p>";
    String text = greeting + "\n\n" + intro + "\n" + code + "\n\n" + ignore + "\n";
    return new SecureEmail(toEmail, subject, html, text);
  }
}
