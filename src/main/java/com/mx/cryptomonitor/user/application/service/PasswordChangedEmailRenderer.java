package com.mx.cryptomonitor.user.application.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

/**
 * Aviso de seguridad por cambio de contraseña en es/en (ADR-0057 D2.3): fecha y hora en la zona del
 * usuario, cuenta enmascarada y dispositivo resumido. Sin enlaces con token: el botón lleva a pedir
 * un enlace nuevo.
 */
@Component
public class PasswordChangedEmailRenderer {

  public SecureEmail render(
      String toEmail,
      String firstName,
      UUID userId,
      Instant changedAt,
      String timezone,
      String locale,
      String device,
      String ipMasked,
      String recoverUrl) {
    boolean english = "en".equals(locale);
    ZoneId zone = zoneOrDefault(timezone);
    DateTimeFormatter formatter =
        DateTimeFormatter.ofPattern(
            english ? "MMM d, yyyy 'at' HH:mm" : "d 'de' MMMM 'de' yyyy 'a las' HH:mm",
            english ? Locale.ENGLISH : Locale.forLanguageTag("es-MX"));
    String when = formatter.format(changedAt.atZone(zone)) + " (" + zone.getId() + ")";
    String account = maskAccount(userId);
    String origin = describeOrigin(english, device, ipMasked);

    String subject =
        english ? "Your password was changed" : "Se cambió la contraseña de tu cuenta";
    String plainName = firstName == null || firstName.isBlank() ? "" : firstName.trim();
    String greeting =
        english
            ? (plainName.isEmpty() ? "Hi," : "Hi " + plainName + ",")
            : (plainName.isEmpty() ? "Hola," : "Hola " + plainName + ",");
    String body =
        english
            ? "The password of account " + account + " was changed on " + when + origin + "."
            : "La contraseña de la cuenta " + account + " se cambió el " + when + origin + ".";
    String notYou =
        english
            ? "If it wasn't you, recover your account now:"
            : "Si no fuiste tú, recupera tu cuenta ahora:";
    String action = english ? "Recover my account" : "Recuperar mi cuenta";

    // El nombre y el dispositivo vienen del usuario o de la petición: se escapan en el HTML.
    String html =
        "<p>"
            + HtmlUtils.htmlEscape(greeting)
            + "</p><p>"
            + HtmlUtils.htmlEscape(body)
            + "</p><p>"
            + HtmlUtils.htmlEscape(notYou)
            + " <a href=\""
            + HtmlUtils.htmlEscape(recoverUrl)
            + "\">"
            + action
            + "</a></p>";
    String text = greeting + "\n\n" + body + "\n\n" + notYou + "\n" + recoverUrl + "\n";
    return new SecureEmail(toEmail, subject, html, text);
  }

  /** Últimos 4 caracteres hexadecimales del id: {@code ****-****-7f3a}. */
  static String maskAccount(UUID userId) {
    String hex = userId.toString().replace("-", "");
    return "****-****-" + hex.substring(hex.length() - 4);
  }

  private static String describeOrigin(boolean english, String device, String ipMasked) {
    boolean hasDevice = device != null && !device.isBlank();
    boolean hasIp = ipMasked != null && !ipMasked.isBlank();
    if (!hasDevice && !hasIp) {
      return "";
    }
    StringBuilder origin = new StringBuilder(english ? " from " : " desde ");
    if (hasDevice) {
      origin.append(device);
    }
    if (hasIp) {
      origin.append(hasDevice ? ", IP " : "IP ").append(ipMasked);
    }
    return origin.toString();
  }

  private static ZoneId zoneOrDefault(String timezone) {
    try {
      return timezone == null || timezone.isBlank()
          ? ZoneId.of("America/Mexico_City")
          : ZoneId.of(timezone);
    } catch (RuntimeException ex) {
      return ZoneId.of("America/Mexico_City");
    }
  }
}
