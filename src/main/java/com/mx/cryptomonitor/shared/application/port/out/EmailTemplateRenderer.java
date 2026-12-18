package com.mx.cryptomonitor.shared.application.port.out;

import java.util.Map;

/**
 * Rellena una plantilla de correo exportada (ADR-0059 D2). El HTML escapa todos los valores; el
 * texto plano y el asunto no se interpretan como HTML.
 */
public interface EmailTemplateRenderer {

  /**
   * @param locale {@code es} o {@code en}; cualquier otro valor usa {@code es}
   * @param variables exactamente las de {@link EmailTemplate#variables()}; {@code null} vale vacío
   * @throws IllegalArgumentException si falta o sobra una variable, o si una URL no es segura
   */
  RenderedEmail render(EmailTemplate template, String locale, Map<String, String> variables);

  /** {@code html} y {@code text} pueden llevar datos personales o secretos: nunca a los logs. */
  record RenderedEmail(String subject, String html, String text) {

    @Override
    public String toString() {
      return "RenderedEmail[subject=" + subject + ", html=<redacted>, text=<redacted>]";
    }
  }
}
