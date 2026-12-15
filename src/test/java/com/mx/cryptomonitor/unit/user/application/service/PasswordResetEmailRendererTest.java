package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.application.service.PasswordResetEmailRenderer;

class PasswordResetEmailRendererTest {

  private static final String LINK = "https://app.example.com/es/reset-password?token=abc_DEF-1";

  private final PasswordResetEmailRenderer renderer = new PasswordResetEmailRenderer();

  @Test
  void firstNameIsHtmlEscapedSoAUserCannotInjectMarkupIntoTheEmail() {
    SecureEmail email =
        renderer.render("ana@example.com", "<a href=\"https://evil\">x</a>", LINK, "es", 30);

    assertThat(email.html())
        .doesNotContain("<a href=\"https://evil\">")
        .contains("&lt;a href=")
        .contains("href=\"" + LINK + "\"");
    assertThat(email.to()).isEqualTo("ana@example.com");
  }

  @Test
  void spanishIsTheDefaultCopy() {
    SecureEmail email = renderer.render("ana@example.com", "Ana", LINK, "es", 30);

    assertThat(email.subject()).isEqualTo("Restablece tu contraseña");
    assertThat(email.html()).contains("Hola Ana,");
    assertThat(email.text()).contains(LINK + "\n").contains("30 minutos");
  }

  @Test
  void englishLocaleUsesEnglishCopy() {
    SecureEmail email = renderer.render("ana@example.com", "Ana", LINK, "en", 30);

    assertThat(email.subject()).isEqualTo("Reset your password");
    assertThat(email.html()).contains("Hi Ana,");
    assertThat(email.text()).contains(LINK).contains("30 minutes");
  }

  @Test
  void missingNameUsesABareGreeting() {
    SecureEmail email = renderer.render("ana@example.com", "  ", LINK, "es", 30);

    assertThat(email.html()).startsWith("<p>Hola,</p>");
    assertThat(email.text()).startsWith("Hola,\n");
  }

  @Test
  void toStringNeverShowsTheLinkOrRecipient() {
    SecureEmail email = renderer.render("ana@example.com", "Ana", LINK, "es", 30);

    assertThat(email.toString()).doesNotContain("abc_DEF-1", "ana@example.com");
  }
}
