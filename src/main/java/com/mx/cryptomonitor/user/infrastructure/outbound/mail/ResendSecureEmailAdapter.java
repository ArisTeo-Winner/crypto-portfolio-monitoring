package com.mx.cryptomonitor.user.infrastructure.outbound.mail;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;

import lombok.extern.slf4j.Slf4j;

/**
 * Envía un correo ya armado con Resend ({@code POST /emails}). Corre en su propio executor: la
 * petición HTTP del usuario no espera al proveedor (ADR-0055 D4).
 *
 * <p>La llave viaja en {@code Authorization: Bearer}; ni la llave, ni el destinatario, ni el cuerpo
 * (lleva el token) se escriben en logs. Sin configuración (entorno local) no se envía nada.
 */
@Component
@Slf4j
public class ResendSecureEmailAdapter implements SecureEmailSender {

  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

  private final WebClient webClient;
  private final String apiKey;
  private final String from;

  public ResendSecureEmailAdapter(
      WebClient.Builder webClientBuilder,
      @Value("${resend.base-url:https://api.resend.com}") String baseUrl,
      @Value("${resend.api-key:}") String apiKey,
      @Value("${resend.from:}") String from) {
    this.webClient = webClientBuilder.clone().baseUrl(baseUrl).build();
    this.apiKey = apiKey == null ? "" : apiKey.trim();
    this.from = from == null ? "" : from.trim();
  }

  @Override
  @Async("passwordResetMailExecutor")
  public void send(SecureEmail email) {
    if (apiKey.isEmpty() || from.isEmpty()) {
      log.warn("Resend no configurado (RESEND_API_KEY/RESEND_FROM); no se envía el correo");
      return;
    }
    try {
      webClient
          .post()
          .uri("/emails")
          .headers(headers -> headers.setBearerAuth(apiKey))
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue(body(email))
          .retrieve()
          .toBodilessEntity()
          .block(REQUEST_TIMEOUT);
    } catch (WebClientResponseException ex) {
      log.warn("Resend rechazó el correo: HTTP {}", ex.getStatusCode().value());
    } catch (RuntimeException ex) {
      log.warn("No se pudo enviar el correo: {}", ex.getClass().getSimpleName());
    }
  }

  Map<String, Object> body(SecureEmail email) {
    return Map.of(
        "from", from,
        "to", List.of(email.to()),
        "subject", email.subject(),
        "html", email.html(),
        "text", email.text());
  }
}
