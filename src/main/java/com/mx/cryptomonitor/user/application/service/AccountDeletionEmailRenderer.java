package com.mx.cryptomonitor.user.application.service;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.application.port.out.EmailTemplate;
import com.mx.cryptomonitor.shared.application.port.out.EmailTemplateRenderer;
import com.mx.cryptomonitor.shared.application.port.out.EmailTemplateRenderer.RenderedEmail;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

/**
 * Correos C1, C2 y C2c de ADR-0058, en es/en. El diseño vive en {@code
 * email-templates/emails/account-deletion-*.tsx} (ADR-0059); aquí solo se arman las variables.
 */
@Component
public class AccountDeletionEmailRenderer {

  private static final DateTimeFormatter UTC_FORMAT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);
  private static final ZoneId FALLBACK_ZONE = ZoneId.of("America/Mexico_City");

  private final EmailTemplateRenderer templates;

  public AccountDeletionEmailRenderer(EmailTemplateRenderer templates) {
    this.templates = templates;
  }

  /** C1: código y enlace para confirmar. */
  public SecureEmail code(
      String toEmail, String locale, String code, String confirmUrl, long expiresInMinutes) {
    return toSecure(
        toEmail,
        templates.render(
            EmailTemplate.ACCOUNT_DELETION_CODE,
            locale,
            Map.of(
                "code",
                code,
                "confirmUrl",
                confirmUrl,
                "expiresInMinutes",
                Long.toString(expiresInMinutes))));
  }

  /** C2: fecha del borrado en la zona del usuario y en UTC, más el enlace para cancelar. */
  public SecureEmail scheduled(
      String toEmail, String locale, Instant scheduledFor, String timezone, String cancelUrl) {
    return toSecure(
        toEmail,
        templates.render(
            EmailTemplate.ACCOUNT_DELETION_SCHEDULED,
            locale,
            Map.of(
                "scheduledForLocal",
                localDate(scheduledFor, timezone, locale),
                "scheduledForUtc",
                UTC_FORMAT.format(scheduledFor),
                "cancelUrl",
                cancelUrl)));
  }

  /** C2c: aviso de cancelación, sin enlaces. */
  public SecureEmail cancelled(String toEmail, String locale) {
    return toSecure(
        toEmail, templates.render(EmailTemplate.ACCOUNT_DELETION_CANCELLED, locale, Map.of()));
  }

  /** C3: último correo a esta dirección; se arma antes de anonimizarla. */
  public SecureEmail deleted(String toEmail, String locale) {
    return toSecure(toEmail, templates.render(EmailTemplate.ACCOUNT_DELETED, locale, Map.of()));
  }

  static String localDate(Instant instant, String timezone, String locale) {
    ZoneId zone = zoneOf(timezone);
    DateTimeFormatter formatter =
        "en".equals(locale)
            ? DateTimeFormatter.ofPattern("MMMM d, yyyy, h:mm a", Locale.ENGLISH)
            : DateTimeFormatter.ofPattern(
                "d 'de' MMMM 'de' yyyy, HH:mm", Locale.forLanguageTag("es-MX"));
    return formatter.format(instant.atZone(zone)) + " (" + zone.getId() + ")";
  }

  private static ZoneId zoneOf(String timezone) {
    if (timezone == null || timezone.isBlank()) {
      return FALLBACK_ZONE;
    }
    try {
      return ZoneId.of(timezone.strip());
    } catch (DateTimeException ex) {
      return FALLBACK_ZONE;
    }
  }

  private static SecureEmail toSecure(String toEmail, RenderedEmail email) {
    return new SecureEmail(toEmail, email.subject(), email.html(), email.text());
  }
}
