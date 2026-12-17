package com.mx.cryptomonitor.user.application.port.out;

/**
 * Envío de un correo ya armado que contiene un secreto (enlace con token). Neutral al caso de uso:
 * hoy lo usa la recuperación de contraseña (ADR-0055) y es la semilla del puerto seguro de
 * ADR-0056.
 *
 * <p>La implementación es asíncrona y no pasa por eventos ni outbox: el cuerpo nunca se persiste.
 */
public interface SecureEmailSender {

  void send(SecureEmail email);

  /**
   * @param html y text llevan el secreto: nunca deben aparecer en logs
   */
  record SecureEmail(String to, String subject, String html, String text) {

    @Override
    public String toString() {
      return "SecureEmail[to=<redacted>, subject="
          + subject
          + ", html=<redacted>, text=<redacted>]";
    }
  }
}
