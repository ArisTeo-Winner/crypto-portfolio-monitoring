package com.mx.cryptomonitor.unit.shared.infrastructure.outbound.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.mx.cryptomonitor.shared.application.port.out.EmailTemplate;
import com.mx.cryptomonitor.shared.application.port.out.EmailTemplateRenderer.RenderedEmail;
import com.mx.cryptomonitor.shared.infrastructure.outbound.mail.MustacheEmailTemplateRenderer;

class MustacheEmailTemplateRendererTest {

  private static final String URL = "https://app.example.com/es/dashboard";
  private final MustacheEmailTemplateRenderer renderer = new MustacheEmailTemplateRenderer();

  private static Map<String, String> vars(String firstName, String url) {
    Map<String, String> vars = new HashMap<>();
    vars.put("firstName", firstName);
    vars.put("dashboardUrl", url);
    return vars;
  }

  @Test
  void escapesTheNameInTheHtmlButKeepsItLiteralInThePlainText() {
    RenderedEmail mail =
        renderer.render(EmailTemplate.WELCOME, "es", vars("<script>alert(1)</script>&", URL));

    assertThat(mail.html())
        .contains("&lt;script&gt;alert(1)&lt;/script&gt;&amp;")
        .doesNotContain("<script>alert(1)</script>");
    assertThat(mail.text()).contains("¡Hola, <script>alert(1)</script>&!");
  }

  @Test
  void leavesNoPlaceholderBehindAndUsesTheUrlInTheButtonAndTheFallbackLink() {
    RenderedEmail mail = renderer.render(EmailTemplate.WELCOME, "es", vars("Ana", URL));

    assertThat(mail.subject()).isEqualTo("Tu cuenta está lista");
    assertThat(mail.html()).contains("¡Hola, Ana!").contains("href=\"" + URL + "\"");
    assertThat(mail.html()).doesNotContain("{{").doesNotContain("}}");
    assertThat(mail.text()).contains("Ir a mi portafolio: " + URL).doesNotContain("{{");
  }

  @Test
  void withoutANameItUsesTheGenericGreeting() {
    RenderedEmail mail = renderer.render(EmailTemplate.WELCOME, "en", vars("", URL));

    assertThat(mail.subject()).isEqualTo("Your account is ready");
    assertThat(mail.html()).contains("Welcome!").doesNotContain("Welcome, ");
    assertThat(mail.text()).startsWith("Welcome!\n");
  }

  @Test
  void aNullNameIsTreatedAsEmpty() {
    RenderedEmail mail = renderer.render(EmailTemplate.WELCOME, "es", vars(null, URL));

    assertThat(mail.text()).startsWith("¡Te damos la bienvenida!\n");
  }

  @ParameterizedTest
  @ValueSource(strings = {"fr", "", "EN-us"})
  void anUnknownLocaleFallsBackToSpanish(String locale) {
    assertThat(renderer.render(EmailTemplate.WELCOME, locale, vars("Ana", URL)).subject())
        .isEqualTo("Tu cuenta está lista");
  }

  @Test
  void theLocaleIsCaseInsensitive() {
    assertThat(renderer.render(EmailTemplate.WELCOME, " EN ", vars("Ana", URL)).subject())
        .isEqualTo("Your account is ready");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "javascript:alert(1)",
        "http://evil.example.com/x",
        "data:text/html,hi",
        "https://user:pass@evil.example.com",
        "//evil.example.com",
        "not a url",
        ""
      })
  void rejectsUnsafeUrls(String url) {
    assertThatThrownBy(() -> renderer.render(EmailTemplate.WELCOME, "es", vars("Ana", url)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("dashboardUrl");
  }

  @ParameterizedTest
  @ValueSource(strings = {"http://localhost:3000/es/dashboard", "http://127.0.0.1/es/dashboard"})
  void acceptsPlainHttpOnlyForLocalDevelopment(String url) {
    assertThat(renderer.render(EmailTemplate.WELCOME, "es", vars("Ana", url)).html())
        .contains(url);
  }

  @Test
  void rejectsMissingOrExtraVariables() {
    assertThatThrownBy(
            () -> renderer.render(EmailTemplate.WELCOME, "es", Map.of("dashboardUrl", URL)))
        .isInstanceOf(IllegalArgumentException.class);

    Map<String, String> extra = vars("Ana", URL);
    extra.put("resetToken", "secret");
    assertThatThrownBy(() -> renderer.render(EmailTemplate.WELCOME, "es", extra))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("secret");
  }

  @Test
  void toStringNeverPrintsTheBody() {
    RenderedEmail mail = renderer.render(EmailTemplate.WELCOME, "es", vars("Ana", URL));

    assertThat(mail.toString()).doesNotContain("Ana").doesNotContain(URL);
  }
}
