package com.mx.cryptomonitor.shared.application.port.out;

import java.util.Set;

/**
 * Plantillas de correo exportadas de React Email a {@code classpath:templates/email} (ADR-0059).
 * Cada una declara exactamente las variables que su HTML, texto y asunto pueden usar; el adaptador
 * verifica al arrancar que los archivos coincidan.
 */
public enum EmailTemplate {
  WELCOME("welcome", Set.of("firstName", "dashboardUrl")),
  ACCOUNT_DELETION_CODE("account-deletion-code", Set.of("code", "confirmUrl", "expiresInMinutes")),
  ACCOUNT_DELETION_SCHEDULED(
      "account-deletion-scheduled", Set.of("scheduledForLocal", "scheduledForUtc", "cancelUrl")),
  ACCOUNT_DELETION_CANCELLED("account-deletion-cancelled", Set.of()),
  ACCOUNT_DELETED("account-deleted", Set.of());

  private final String fileName;
  private final Set<String> variables;

  EmailTemplate(String fileName, Set<String> variables) {
    this.fileName = fileName;
    this.variables = Set.copyOf(variables);
  }

  public String fileName() {
    return fileName;
  }

  public Set<String> variables() {
    return variables;
  }

  /** Las variables cuyo nombre termina en {@code Url} solo aceptan URLs seguras (ADR-0059 S2). */
  public static boolean isUrlVariable(String name) {
    return name.endsWith("Url");
  }
}
