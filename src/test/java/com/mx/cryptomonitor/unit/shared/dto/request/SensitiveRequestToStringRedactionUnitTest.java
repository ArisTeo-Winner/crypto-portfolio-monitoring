package com.mx.cryptomonitor.unit.shared.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.application.dto.request.ForgotPasswordRequest;
import com.mx.cryptomonitor.user.application.dto.request.PasswordChangeRequest;
import com.mx.cryptomonitor.user.application.dto.request.ResetPasswordRequest;
import com.mx.cryptomonitor.user.application.dto.request.UserRegistrationRequest;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;

class SensitiveRequestToStringRedactionUnitTest {

  @Test
  void passwordChangeRequestToString_mustRedactSecrets() {
    String currentPassword = "Current123!";
    String newPassword = "NewPassword123!";
    PasswordChangeRequest request = new PasswordChangeRequest(currentPassword, newPassword);

    String rendered = request.toString();

    assertThat(rendered).doesNotContain(currentPassword);
    assertThat(rendered).doesNotContain(newPassword);
    assertThat(rendered).contains("<redacted>");
  }

  @Test
  void userRegistrationRequestToString_mustRedactCredentials() {
    String password = "Password123!";
    UserRegistrationRequest request =
        new UserRegistrationRequest(
            "leo_user",
            "leo@example.com",
            password,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    String rendered = request.toString();

    assertThat(rendered).contains("username=leo_user");
    assertThat(rendered).contains("email=leo@example.com");
    assertThat(rendered).doesNotContain(password);
    assertThat(rendered).contains("<redacted>");
  }

  @Test
  void resetPasswordRequestToString_mustRedactTokenAndPassword() {
    String token = "pwreset-token-value";
    String newPassword = "NewPassword123!";

    String rendered = new ResetPasswordRequest(token, newPassword).toString();

    assertThat(rendered).doesNotContain(token);
    assertThat(rendered).doesNotContain(newPassword);
    assertThat(rendered).contains("<redacted>");
  }

  @Test
  void forgotPasswordRequestToString_mustRedactEmail() {
    String rendered = new ForgotPasswordRequest("leo@example.com", "es").toString();

    assertThat(rendered).doesNotContain("leo@example.com");
    assertThat(rendered).contains("<redacted>");
  }

  @Test
  void secureEmailToString_mustRedactRecipientAndBody() {
    String link = "https://app.example.com/es/reset-password?token=pwreset-token-value";
    SecureEmail email =
        new SecureEmail(
            "leo@example.com", "Asunto", "<a href=\"" + link + "\">x</a>", link + "\n");

    String rendered = email.toString();

    assertThat(rendered).doesNotContain("leo@example.com");
    assertThat(rendered).doesNotContain("pwreset-token-value");
    assertThat(rendered).contains("<redacted>");
  }
}
