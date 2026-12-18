package com.mx.cryptomonitor.integration.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

import com.mx.cryptomonitor.integration.user.support.UserModuleIntegrationTest;
import com.mx.cryptomonitor.user.application.dto.request.LoginRequest;
import com.mx.cryptomonitor.user.application.dto.request.UserRegistrationRequest;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.domain.repository.SessionRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import jakarta.servlet.http.Cookie;

/**
 * Recuperación de contraseña de punta a punta (ADR-0055) contra Postgres y Redis reales. El correo
 * se sustituye: se captura el enlace que se habría enviado.
 */
class PasswordRecoveryIT extends UserModuleIntegrationTest {

  private static final String OLD_PASSWORD = "StrongP@ssw0rd!2026";
  private static final String NEW_PASSWORD = "N3wStr0ng#Pass";

  @MockitoBean private SecureEmailSender mailPort;
  @Autowired private SessionRepository sessionRepository;
  @Autowired private UserRepository userRepository;

  @DynamicPropertySource
  static void disableIpRateLimit(DynamicPropertyRegistry registry) {
    registry.add("security.password-reset-rate-limit.enabled", () -> "false");
  }

  @BeforeEach
  void resetMailMock() {
    clearInvocations(mailPort);
  }

  @Test
  void unknownEmailAnswersTheSameAndSendsNothing() throws Exception {
    String unknown = "nadie_" + UUID.randomUUID() + "@test.local";
    forgot(unknown, "es").andExpect(status().isAccepted());

    // Solo importa el destinatario desconocido: correos asíncronos de registros hechos en otras
    // pruebas de la clase pueden llegar al mock dentro de esta misma ventana.
    verify(mailPort, after(1_000).never())
        .send(org.mockito.ArgumentMatchers.argThat(mail -> unknown.equalsIgnoreCase(mail.to())));
  }

  @Test
  void resetSetsTheNewPasswordAndClosesEverySession() throws Exception {
    String email = register();
    String refreshToken = loginRefreshToken(email, OLD_PASSWORD);

    forgot(email.toUpperCase(), "en").andExpect(status().isAccepted());
    SecureEmail mail = capturedMail();
    assertThat(mail.subject()).isEqualTo("Reset your password");
    assertThat(mail.text()).contains("http://localhost:3000/en/reset-password?token=");
    String token = tokenOf(mail);

    reset(token, NEW_PASSWORD).andExpect(status().isNoContent());

    login(email, OLD_PASSWORD).andExpect(status().isUnauthorized());
    login(email, NEW_PASSWORD).andExpect(status().isOk());
    mockMvc
        .perform(post("/api/v1/tokens/refresh").cookie(new Cookie("refresh_token", refreshToken)))
        .andExpect(status().isUnauthorized());
    UUID userId = userRepository.findByEmailIgnoreCase(email).orElseThrow().getId();
    assertThat(
            sessionRepository.findAll().stream()
                .filter(s -> s.getUser().getId().equals(userId))
                .filter(s -> s.isActive())
                .count())
        .as("solo la sesión del login con la contraseña nueva sigue activa")
        .isEqualTo(1);
  }

  @Test
  void tokenWorksOnlyOnce() throws Exception {
    String email = register();
    forgot(email, "es").andExpect(status().isAccepted());
    String token = tokenOf(capturedMail());

    reset(token, NEW_PASSWORD).andExpect(status().isNoContent());

    reset(token, "An0ther#Pass")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("PASSWORD_RESET_TOKEN_INVALID"));
  }

  @Test
  void aNewerLinkDoesNotInvalidateTheOlderOneButUsingAnyBurnsTheRest() throws Exception {
    String email = register();
    forgot(email, "es").andExpect(status().isAccepted());
    forgot(email, "es").andExpect(status().isAccepted());
    ArgumentCaptor<SecureEmail> mails = ArgumentCaptor.forClass(SecureEmail.class);
    verify(mailPort, timeout(5_000).times(2)).send(mails.capture());
    List<SecureEmail> sent = mails.getAllValues();

    reset(tokenOf(sent.get(0)), NEW_PASSWORD).andExpect(status().isNoContent());
    reset(tokenOf(sent.get(1)), "An0ther#Pass")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("PASSWORD_RESET_TOKEN_INVALID"));
  }

  @Test
  void withThreeLiveLinksAFourthRequestSendsNothingAndEvictsNone() throws Exception {
    String email = register();
    for (int i = 0; i < 4; i++) {
      forgot(email, "es").andExpect(status().isAccepted());
    }
    ArgumentCaptor<SecureEmail> mails = ArgumentCaptor.forClass(SecureEmail.class);
    verify(mailPort, after(1_500).times(3)).send(mails.capture());

    reset(tokenOf(mails.getAllValues().get(0)), NEW_PASSWORD).andExpect(status().isNoContent());
  }

  @Test
  void weakPasswordIsRejectedWithoutBurningTheToken() throws Exception {
    String email = register();
    forgot(email, "es").andExpect(status().isAccepted());
    String token = tokenOf(capturedMail());

    reset(token, "weakpass")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

    reset(token, NEW_PASSWORD).andExpect(status().isNoContent());
  }

  @Test
  void unknownTokenIsRejected() throws Exception {
    reset("no-existe-" + UUID.randomUUID(), NEW_PASSWORD)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("PASSWORD_RESET_TOKEN_INVALID"));
  }

  @Test
  void invalidRequestsAreValidationErrors() throws Exception {
    forgot("not-an-email", "es")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    forgot("ana@test.local", "../../evil")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
  }

  private org.springframework.test.web.servlet.ResultActions forgot(String email, String locale)
      throws Exception {
    String body =
        objectMapper.writeValueAsString(
            java.util.Map.of("email", email, "locale", locale == null ? "es" : locale));
    return mockMvc.perform(
        post("/api/v1/auth/password/forgot").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  private org.springframework.test.web.servlet.ResultActions reset(String token, String password)
      throws Exception {
    String body =
        objectMapper.writeValueAsString(java.util.Map.of("token", token, "newPassword", password));
    return mockMvc.perform(
        post("/api/v1/auth/password/reset").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  private org.springframework.test.web.servlet.ResultActions login(String email, String password)
      throws Exception {
    return mockMvc.perform(
        post("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(new LoginRequest(email, password))));
  }

  private String loginRefreshToken(String email, String password) throws Exception {
    MvcResult result = login(email, password).andExpect(status().isOk()).andReturn();
    String setCookie = result.getResponse().getHeader("Set-Cookie");
    assertThat(setCookie).contains("refresh_token=");
    return setCookie.split("refresh_token=")[1].split(";")[0];
  }

  private SecureEmail capturedMail() {
    ArgumentCaptor<SecureEmail> mail = ArgumentCaptor.forClass(SecureEmail.class);
    verify(mailPort, timeout(5_000)).send(mail.capture());
    return mail.getValue();
  }

  /** El enlace va en su propia línea del texto plano; el token termina con el salto de línea. */
  private static String tokenOf(SecureEmail mail) {
    String text = mail.text();
    int start = text.indexOf("token=") + "token=".length();
    int end = text.indexOf('\n', start);
    return java.net.URLDecoder.decode(
        text.substring(start, end), java.nio.charset.StandardCharsets.UTF_8);
  }

  private String register() throws Exception {
    String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    String email = "reset_" + suffix + "@test.local";
    UserRegistrationRequest registration =
        new UserRegistrationRequest(
            "reset_" + suffix,
            email,
            OLD_PASSWORD,
            "Test",
            "User",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    mockMvc
        .perform(
            post("/api/v1/users/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(registration)))
        .andExpect(status().isCreated());
    // ADR-0057: el registro dispara aparte el correo con el código de verificación. Se espera a
    // que llegue y se descarta, para que las aserciones solo vean correos de recuperación.
    verify(mailPort, timeout(5_000))
        .send(
            org.mockito.ArgumentMatchers.argThat(
                mail -> mail.to().equals(email) && mail.subject().equals("Verifica tu correo")));
    clearInvocations(mailPort);
    return email;
  }
}
