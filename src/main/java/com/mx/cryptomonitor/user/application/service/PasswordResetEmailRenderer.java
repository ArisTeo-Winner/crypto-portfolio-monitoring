package com.mx.cryptomonitor.user.application.service;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

/** Texto del correo de recuperación de contraseña en es/en (ADR-0055). */
@Component
public class PasswordResetEmailRenderer {

  public SecureEmail render(
      String toEmail, String firstName, String resetLink, String locale, long expiresInMinutes) {
    boolean english = "en".equals(locale);
    // El nombre lo escribe el usuario: sin escapar podría inyectar marcado en el correo.
    String name =
        firstName == null || firstName.isBlank() ? "" : HtmlUtils.htmlEscape(firstName.trim());
    String href = HtmlUtils.htmlEscape(resetLink);

    String subject = english ? "Reset your password" : "Restablece tu contraseña";
    String greeting =
        english
            ? (name.isEmpty() ? "Hi," : "Hi " + name + ",")
            : (name.isEmpty() ? "Hola," : "Hola " + name + ",");
    String intro =
        english
            ? "We received a request to reset your password. Use this link within "
                + expiresInMinutes
                + " minutes:"
            : "Recibimos una solicitud para restablecer tu contraseña. Usa este enlace en los"
                + " próximos "
                + expiresInMinutes
                + " minutos:";
    String action = english ? "Reset password" : "Restablecer contraseña";
    String ignore =
        english
            ? "If you didn't ask for this, ignore this email; your password won't change."
            : "Si no lo pediste, ignora este correo; tu contraseña no cambiará.";
    String sessions =
        english
            ? "Changing your password signs you out of every device."
            : "Al cambiar tu contraseña se cerrará tu sesión en todos los dispositivos.";

    String html =
        "<p>"
            + greeting
            + "</p><p>"
            + intro
            + "</p><p><a href=\""
            + href
            + "\">"
            + action
            + "</a></p><p>"
            + sessions
            + "</p><p>"
            + ignore
            + "</p>";
    // En texto plano el nombre va sin escapar: no se interpreta como HTML.
    String plainGreeting =
        firstName == null || firstName.isBlank()
            ? (english ? "Hi," : "Hola,")
            : (english ? "Hi " : "Hola ") + firstName.trim() + ",";
    String text =
        plainGreeting
            + "\n\n"
            + intro
            + "\n"
            + resetLink
            + "\n\n"
            + sessions
            + "\n"
            + ignore
            + "\n";

    return new SecureEmail(toEmail, subject, html, text);
  }
}
