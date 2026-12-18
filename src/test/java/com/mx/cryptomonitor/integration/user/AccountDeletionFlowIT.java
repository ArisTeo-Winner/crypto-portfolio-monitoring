package com.mx.cryptomonitor.integration.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.integration.user.support.UserModuleIntegrationTest;
import com.mx.cryptomonitor.user.application.dto.request.LoginRequest;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.application.service.RefreshTokenStoreService;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.model.UserStatus;
import com.mx.cryptomonitor.user.domain.repository.AccountDeletionRequestRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import jakarta.servlet.http.Cookie;

/**
 * ADR-0058 F1 de punta a punta contra Postgres y Redis reales: pedir con la frase, confirmar con
 * código o con el enlace, login bloqueado en gracia y cancelación de un solo uso. El correo se
 * sustituye para leer el código y los enlaces que se habrían enviado.
 */
class AccountDeletionFlowIT extends UserModuleIntegrationTest {

  private static final String PASSWORD = "StrongP@ssw0rd!2026";
  private static final Pattern CODE = Pattern.compile("(?m)^(\\d{6})$");
  private static final Pattern CONFIRM_TOKEN =
      Pattern.compile("/account/delete/confirm\\?token=([A-Za-z0-9_-]{43})");
  private static final Pattern CANCEL_TOKEN =
      Pattern.compile("/account/delete/cancel\\?token=([A-Za-z0-9_-]{43})");

  @MockitoBean private SecureEmailSender mailPort;
  @MockitoSpyBean private RefreshTokenStoreService refreshTokenStoreService;
  @Autowired private UserRepository userRepository;
  @Autowired private AccountDeletionRequestRepository deletionRepository;

  @BeforeEach
  void resetMailMock() {
    clearInvocations(mailPort);
  }

  @Test
  void confirmWithCodeBlocksLoginUntilTheCancelLinkIsUsed() throws Exception {
    Tokens tokens = registerAndLogin();
    String email = verifiedEmailOf(tokens);

    requestDeletion(tokens, "ELIMINAR MI CUENTA", "es")
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.status").value("CHALLENGE_SENT"))
        .andExpect(jsonPath("$.resendsRemaining").value(3));
    mockMvc
        .perform(get("/api/v1/me/account/deletion").header("Authorization", bearer(tokens)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("CHALLENGE_SENT"));
    String code = find(CODE, mail("Código para eliminar tu cuenta").text());

    confirmWithCode(tokens, code.equals("000000") ? "000001" : "000000")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_CODE_INVALID"))
        .andExpect(jsonPath("$.errors[0]").value("attemptsRemaining=4"));
    confirmWithCode(tokens, code)
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.status").value("DELETION_PENDING"))
        .andExpect(jsonPath("$.gracePeriodDays").value(14));

    assertThat(userRepository.findByEmailIgnoreCase(email).orElseThrow().getStatus())
        .isEqualTo(UserStatus.DELETION_PENDING);
    mockMvc
        .perform(get("/api/v1/users/me").header("Authorization", bearer(tokens)))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/v1/tokens/refresh")
                .cookie(new Cookie("refresh_token", tokens.refreshToken())))
        .andExpect(status().isUnauthorized());
    login(email)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_PENDING"));

    String cancelToken = find(CANCEL_TOKEN, mail("Recibimos tu solicitud de eliminación").text());
    cancel(cancelToken).andExpect(status().isNoContent());
    cancel(cancelToken)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_CANCEL_LINK_INVALID"));

    assertThat(userRepository.findByEmailIgnoreCase(email).orElseThrow().getStatus())
        .isEqualTo(UserStatus.ACTIVE);
    mail("Cancelaste la eliminación de tu cuenta");
    login(email).andExpect(status().isOk());
  }

  @Test
  void refreshIsRejectedInGraceEvenIfRedisRevocationNeverHappened() throws Exception {
    Tokens tokens = registerAndLogin();
    verifiedEmailOf(tokens);
    // Simulates Redis failing after commit: the refresh token stays unrevoked in Redis.
    doNothing().when(refreshTokenStoreService).revokeAllByUserId(any());

    requestDeletion(tokens, "ELIMINAR MI CUENTA", "es").andExpect(status().isAccepted());
    String code = find(CODE, mail("Código para eliminar tu cuenta").text());
    confirmWithCode(tokens, code).andExpect(status().isAccepted());

    assertThat(refreshTokenStoreService.findByRawToken(tokens.refreshToken()).orElseThrow().revoked())
        .isFalse();
    mockMvc
        .perform(
            post("/api/v1/tokens/refresh")
                .cookie(new Cookie("refresh_token", tokens.refreshToken())))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_PENDING"));
    assertThat(refreshTokenStoreService.findByRawToken(tokens.refreshToken()).orElseThrow().revoked())
        .isTrue();
  }

  @Test
  void confirmWithTheEmailButtonWorksWithoutSessionAndOnlyOnce() throws Exception {
    Tokens tokens = registerAndLogin();
    String email = verifiedEmailOf(tokens);

    requestDeletion(tokens, "DELETE MY ACCOUNT", "en").andExpect(status().isAccepted());
    String linkToken = find(CONFIRM_TOKEN, mail("Code to delete your account").text());

    confirmLink(linkToken)
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.status").value("DELETION_PENDING"));
    confirmLink(linkToken)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_LINK_INVALID"));

    User user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
    assertThat(user.getStatus()).isEqualTo(UserStatus.DELETION_PENDING);
    assertThat(deletionRepository.findAll())
        .anySatisfy(d -> assertThat(d.getUserId()).isEqualTo(user.getId()));
    login(email).andExpect(status().isForbidden());
  }

  @Test
  void requestValidatesThePhraseAndTheVerifiedEmail() throws Exception {
    Tokens tokens = registerAndLogin();

    requestDeletion(tokens, "ELIMINAR MI CUENTA", "es")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.errorCode").value("EMAIL_NOT_VERIFIED"));

    verifiedEmailOf(tokens);
    requestDeletion(tokens, "eliminar mi cuenta", "es")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_CONFIRMATION_MISMATCH"));
    requestDeletion(tokens, "ELIMINAR MI CUENTA", "fr")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    mockMvc
        .perform(get("/api/v1/me/account/deletion").header("Authorization", bearer(tokens)))
        .andExpect(status().isNoContent());
  }

  @Test
  void resendWaitsBeforeIssuingAnotherCode() throws Exception {
    Tokens tokens = registerAndLogin();
    verifiedEmailOf(tokens);

    mockMvc
        .perform(post("/api/v1/me/account/deletion/resend").header("Authorization", bearer(tokens)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_NO_ACTIVE_CHALLENGE"));

    requestDeletion(tokens, "ELIMINAR MI CUENTA", "es").andExpect(status().isAccepted());
    mockMvc
        .perform(post("/api/v1/me/account/deletion/resend").header("Authorization", bearer(tokens)))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"))
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_RATE_LIMIT_EXCEEDED"));
  }

  private String verifiedEmailOf(Tokens tokens) throws Exception {
    String email =
        JsonPath.read(
            mockMvc
                .perform(get("/api/v1/users/me").header("Authorization", bearer(tokens)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(),
            "$.email");
    User user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
    user.setEmailVerified(true);
    userRepository.save(user);
    return email;
  }

  private ResultActions requestDeletion(Tokens tokens, String phrase, String locale)
      throws Exception {
    return mockMvc.perform(
        post("/api/v1/me/account/deletion")
            .header("Authorization", bearer(tokens))
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                objectMapper.writeValueAsString(
                    java.util.Map.of("confirmation", phrase, "locale", locale))));
  }

  private ResultActions confirmWithCode(Tokens tokens, String code) throws Exception {
    return mockMvc.perform(
        post("/api/v1/me/account/deletion/confirm")
            .header("Authorization", bearer(tokens))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"code\":\"" + code + "\"}"));
  }

  private ResultActions confirmLink(String token) throws Exception {
    return mockMvc.perform(
        post("/api/v1/auth/account-deletion/confirm-link")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"token\":\"" + token + "\"}"));
  }

  private ResultActions cancel(String token) throws Exception {
    return mockMvc.perform(
        post("/api/v1/auth/account-deletion/cancel")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"token\":\"" + token + "\"}"));
  }

  private ResultActions login(String email) throws Exception {
    return mockMvc.perform(
        post("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))));
  }

  /** Otros correos (verificación del registro) llegan en paralelo: se elige por asunto. */
  private SecureEmail mail(String subject) {
    ArgumentCaptor<SecureEmail> captor = ArgumentCaptor.forClass(SecureEmail.class);
    verify(mailPort, timeout(2_000).atLeastOnce()).send(captor.capture());
    List<SecureEmail> matching =
        captor.getAllValues().stream().filter(m -> subject.equals(m.subject())).toList();
    assertThat(matching).as("correo con asunto %s", subject).isNotEmpty();
    return matching.get(matching.size() - 1);
  }

  private static String find(Pattern pattern, String text) {
    Matcher matcher = pattern.matcher(text);
    assertThat(matcher.find()).as("patrón %s", pattern).isTrue();
    return matcher.group(1);
  }

  private static String bearer(Tokens tokens) {
    return "Bearer " + tokens.accessToken();
  }
}
