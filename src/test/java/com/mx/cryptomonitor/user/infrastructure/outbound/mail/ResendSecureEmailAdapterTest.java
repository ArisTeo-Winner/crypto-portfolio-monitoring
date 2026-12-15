package com.mx.cryptomonitor.user.infrastructure.outbound.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

import reactor.core.publisher.Mono;

class ResendSecureEmailAdapterTest {

  private static final SecureEmail EMAIL =
      new SecureEmail("ana@example.com", "Asunto", "<p>cuerpo</p>", "cuerpo\n");

  @Test
  void bodyCarriesTheRenderedEmailAsIs() {
    ResendSecureEmailAdapter adapter =
        adapter("re_key", "App <no-reply@example.com>", HttpStatus.OK, new AtomicInteger());

    Map<String, Object> body = adapter.body(EMAIL);

    assertThat(body)
        .containsEntry("from", "App <no-reply@example.com>")
        .containsEntry("to", List.of("ana@example.com"))
        .containsEntry("subject", "Asunto")
        .containsEntry("html", "<p>cuerpo</p>")
        .containsEntry("text", "cuerpo\n");
  }

  @Test
  void sendsBearerAuthToTheEmailsEndpoint() {
    AtomicInteger calls = new AtomicInteger();
    StringBuilder seen = new StringBuilder();
    WebClient.Builder builder =
        WebClient.builder()
            .exchangeFunction(
                request -> {
                  calls.incrementAndGet();
                  seen.append(request.method())
                      .append(' ')
                      .append(request.url().getPath())
                      .append(' ')
                      .append(request.headers().getFirst("Authorization"));
                  return Mono.just(ClientResponse.create(HttpStatus.OK).build());
                });
    ResendSecureEmailAdapter adapter =
        new ResendSecureEmailAdapter(
            builder, "https://api.resend.test", "re_key", "no-reply@example.com");

    adapter.send(EMAIL);

    assertThat(calls).hasValue(1);
    assertThat(seen.toString()).isEqualTo("POST /emails Bearer re_key");
  }

  @Test
  void withoutApiKeyNothingIsSent() {
    AtomicInteger calls = new AtomicInteger();

    adapter("", "no-reply@example.com", HttpStatus.OK, calls).send(EMAIL);

    assertThat(calls).hasValue(0);
  }

  @Test
  void withoutSenderNothingIsSent() {
    AtomicInteger calls = new AtomicInteger();

    adapter("re_key", " ", HttpStatus.OK, calls).send(EMAIL);

    assertThat(calls).hasValue(0);
  }

  @Test
  void providerErrorIsSwallowedSoTheCallerNeverFails() {
    AtomicInteger calls = new AtomicInteger();
    ResendSecureEmailAdapter adapter =
        adapter("re_key", "no-reply@example.com", HttpStatus.FORBIDDEN, calls);

    assertThatCode(() -> adapter.send(EMAIL)).doesNotThrowAnyException();
    assertThat(calls).hasValue(1);
  }

  private static ResendSecureEmailAdapter adapter(
      String apiKey, String from, HttpStatus status, AtomicInteger calls) {
    WebClient.Builder builder =
        WebClient.builder()
            .exchangeFunction(
                request -> {
                  calls.incrementAndGet();
                  return Mono.just(ClientResponse.create(status).build());
                });
    return new ResendSecureEmailAdapter(builder, "https://api.resend.test", apiKey, from);
  }
}
