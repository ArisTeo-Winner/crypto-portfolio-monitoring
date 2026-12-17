package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.application.service.EmailVerificationEmailRenderer;
import com.mx.cryptomonitor.user.application.service.PasswordChangedEmailRenderer;

class SecurityEmailRenderersTest {

  private static final UUID USER_ID = UUID.fromString("0f8e2c1a-1111-4222-8333-0000deadbeef");

  @Test
  void passwordChangedShowsLocalTimeMaskedAccountAndNoToken() {
    SecureEmail email =
        new PasswordChangedEmailRenderer()
            .render(
                "ana@example.com",
                "Ana",
                USER_ID,
                Instant.parse("2026-12-16T18:05:00Z"),
                "America/Mexico_City",
                "es",
                "Chrome · Windows",
                "189.203.*.*",
                "https://app.example.com/es/forgot-password");

    assertThat(email.subject()).isEqualTo("Se cambió la contraseña de tu cuenta");
    assertThat(email.text())
        .contains("12:05", "America/Mexico_City", "****-****-beef", "Chrome · Windows")
        .contains("189.203.*.*", "https://app.example.com/es/forgot-password")
        .doesNotContain(USER_ID.toString(), "token");
  }

  @Test
  void passwordChangedEscapesTheNameInHtml() {
    SecureEmail email =
        new PasswordChangedEmailRenderer()
            .render(
                "x@example.com",
                "<script>",
                USER_ID,
                Instant.now(),
                null,
                "en",
                "",
                "",
                "https://app.example.com/en/forgot-password");

    assertThat(email.subject()).isEqualTo("Your password was changed");
    assertThat(email.html()).contains("&lt;script&gt;").doesNotContain("<script>");
  }

  @Test
  void verificationCodeGoesInTheBodyButNeverInTheSubject() {
    SecureEmail email =
        new EmailVerificationEmailRenderer()
            .render(
                "ana@example.com",
                "Ana",
                "042917",
                "https://app.example.com/es/verify-email?token=TKN",
                "es",
                15);

    assertThat(email.subject()).doesNotContain("042917", "TKN");
    assertThat(email.html())
        .contains("https://app.example.com/es/verify-email?token=TKN", "Verificar mi correo");
    assertThat(email.text()).contains("https://app.example.com/es/verify-email?token=TKN");
    assertThat(email.toString()).doesNotContain("TKN");
    assertThat(email.text()).contains("042917", "15 minutos");
    assertThat(email.html()).contains("042917");
    assertThat(email.toString()).doesNotContain("042917", "ana@example.com");
  }
}
