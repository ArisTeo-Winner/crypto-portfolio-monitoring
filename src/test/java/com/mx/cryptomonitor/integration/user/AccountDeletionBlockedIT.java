package com.mx.cryptomonitor.integration.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.integration.user.support.UserModuleIntegrationTest;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.user.domain.model.AuthProvider;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.model.UserAuthProvider;
import com.mx.cryptomonitor.user.domain.repository.UserAuthProviderRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import jakarta.servlet.http.Cookie;
import reactor.core.publisher.Mono;

/**
 * ADR-0058 F0 / P3: {@code DELETE /api/v1/users/me} contra Postgres real cuando otra tabla
 * referencia al usuario sin cascada. Responde 409 {@code ACCOUNT_DELETION_BLOCKED} (no {@code
 * REGISTRATION_CONFLICT}) y la cuenta queda intacta: usuario, sesión y refresh token siguen vivos.
 */
class AccountDeletionBlockedIT extends UserModuleIntegrationTest {

  @MockitoBean private AssetPricePort assetPricePort;
  @Autowired private UserRepository userRepository;
  @Autowired private UserAuthProviderRepository userAuthProviderRepository;

  @DynamicPropertySource
  static void disableDeleteRateLimit(DynamicPropertyRegistry registry) {
    registry.add("security.me-delete-rate-limit.enabled", () -> "false");
  }

  @BeforeEach
  void stubPrices() {
    when(assetPricePort.getCryptoPriceAmount(anyString()))
        .thenReturn(Mono.just(new BigDecimal("100000.00")));
  }

  @Test
  void accountWithTransactionIsNotDeletedAndStaysUsable() throws Exception {
    Tokens tokens = registerLoginAndCreatePortfolio();
    String portfolioId =
        JsonPath.read(
            mockMvc
                .perform(get("/api/v1/me/portfolios").header("Authorization", bearer(tokens)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(),
            "$.items[0].id");
    mockMvc
        .perform(
            post("/api/v1/me/transactions/buy")
                .header("Authorization", bearer(tokens))
                .header("X-Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"assetSymbol":"BTC","assetType":"CRYPTO","quantity":0.5,
                     "pricePerUnit":90000.00,"transactionDate":"2026-06-01T10:00:00Z",
                     "portfolioId":"%s"}
                    """
                        .formatted(portfolioId)))
        .andExpect(status().isCreated());

    assertBlockedAndIntact(tokens);
  }

  @Test
  void accountWithLinkedGoogleIsNotDeletedAndStaysUsable() throws Exception {
    Tokens tokens = registerAndLogin();
    User user = userRepository.findByEmailIgnoreCase(emailOf(tokens)).orElseThrow();
    userAuthProviderRepository.saveAndFlush(
        UserAuthProvider.builder()
            .user(user)
            .authProvider(AuthProvider.GOOGLE)
            .providerId("google-" + UUID.randomUUID())
            .providerEmail(user.getEmail())
            .createdAt(LocalDateTime.now())
            .build());

    assertBlockedAndIntact(tokens);
  }

  @Test
  void accountWithoutReferencesIsDeleted() throws Exception {
    Tokens tokens = registerAndLogin();
    String email = emailOf(tokens);

    mockMvc
        .perform(delete("/api/v1/users/me").header("Authorization", bearer(tokens)))
        .andExpect(status().isNoContent());

    assertThat(userRepository.findByEmailIgnoreCase(email)).isEmpty();
  }

  private void assertBlockedAndIntact(Tokens tokens) throws Exception {
    String email = emailOf(tokens);

    mockMvc
        .perform(delete("/api/v1/users/me").header("Authorization", bearer(tokens)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DELETION_BLOCKED"));

    assertThat(userRepository.findByEmailIgnoreCase(email)).isPresent();
    mockMvc
        .perform(get("/api/v1/users/me").header("Authorization", bearer(tokens)))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            post("/api/v1/tokens/refresh")
                .cookie(new Cookie("refresh_token", tokens.refreshToken())))
        .andExpect(status().isOk());
  }

  private String emailOf(Tokens tokens) throws Exception {
    return JsonPath.read(
        mockMvc
            .perform(get("/api/v1/users/me").header("Authorization", bearer(tokens)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(),
        "$.email");
  }

  private static String bearer(Tokens tokens) {
    return "Bearer " + tokens.accessToken();
  }
}
