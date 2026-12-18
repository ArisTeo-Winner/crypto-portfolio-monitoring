package com.mx.cryptomonitor.integration.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.integration.user.support.UserModuleIntegrationTest;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.application.dto.request.LoginRequest;
import com.mx.cryptomonitor.user.application.port.in.AdvanceAccountErasureUseCase;
import com.mx.cryptomonitor.user.application.port.in.RecordModuleErasureUseCase;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender;
import com.mx.cryptomonitor.user.application.port.out.SecureEmailSender.SecureEmail;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionRequest;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionStatus;
import com.mx.cryptomonitor.user.domain.model.AuthProvider;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.model.UserAuthProvider;
import com.mx.cryptomonitor.user.domain.model.UserStatus;
import com.mx.cryptomonitor.user.domain.repository.AccountDeletionRequestRepository;
import com.mx.cryptomonitor.user.domain.repository.AccountErasureStepRepository;
import com.mx.cryptomonitor.user.domain.repository.UserAuthProviderRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import reactor.core.publisher.Mono;

/**
 * ADR-0058 F2 de punta a punta contra Postgres y Redis reales: una cuenta con portafolio, compra y
 * Google vinculado confirma su eliminación, vence la gracia y la saga borra módulo por módulo hasta
 * dejar la lápida anónima. El job se dispara a mano y la gracia se vence moviendo la fecha.
 */
class AccountErasureSagaIT extends UserModuleIntegrationTest {

  private static final String PASSWORD = "StrongP@ssw0rd!2026";
  private static final Pattern CODE = Pattern.compile("(?m)^(\\d{6})$");

  @MockitoBean private SecureEmailSender mailPort;
  @MockitoBean private AssetPricePort assetPricePort;
  @Autowired private UserRepository userRepository;
  @Autowired private UserAuthProviderRepository authProviderRepository;
  @Autowired private AccountDeletionRequestRepository deletionRepository;
  @Autowired private AccountErasureStepRepository stepRepository;
  @Autowired private TransactionRepository transactionRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private PortfolioEntryRepository portfolioEntryRepository;
  @Autowired private AdvanceAccountErasureUseCase advanceErasure;
  @Autowired private RecordModuleErasureUseCase recordModuleErasure;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void setUp() {
    clearInvocations(mailPort);
    when(assetPricePort.getCryptoPriceAmount(anyString()))
        .thenReturn(Mono.just(new BigDecimal("100000.00")));
  }

  @Test
  void graceEndsAndEveryModuleErasesUntilAnAnonymousTombstoneRemains() throws Exception {
    Tokens tokens = registerLoginAndCreatePortfolio();
    String email = emailOf(tokens);
    User user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
    UUID userId = user.getId();
    buyBitcoin(tokens);
    authProviderRepository.saveAndFlush(
        UserAuthProvider.builder()
            .user(user)
            .authProvider(AuthProvider.GOOGLE)
            .providerId("google-" + UUID.randomUUID())
            .providerEmail(email)
            .createdAt(LocalDateTime.now())
            .build());
    assertThat(transactionRepository.findByUserIdOrderByTransactionDateAscCreatedAtAsc(userId))
        .isNotEmpty();

    UUID requestId = confirmDeletion(tokens, email);
    endGracePeriod(requestId);
    clearInvocations(mailPort);

    advanceErasure.findDueRequests().forEach(advanceErasure::startErasure);

    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertThat(deletionRepository.findById(requestId).orElseThrow().getStatus())
                    .isEqualTo(AccountDeletionStatus.ERASED));

    assertThat(stepRepository.findByRequestId(requestId))
        .extracting(s -> s.getModule())
        .containsExactlyInAnyOrder("statementimport", "transaction", "portfolio");
    assertThat(transactionRepository.findByUserIdOrderByTransactionDateAscCreatedAtAsc(userId))
        .isEmpty();
    assertThat(portfolioRepository.findActiveByUser(userId)).isEmpty();
    assertThat(portfolioEntryRepository.findByUserId(userId)).isEmpty();
    assertThat(authProviderRepository.existsByUserIdAndAuthProvider(userId, AuthProvider.GOOGLE))
        .isFalse();

    User tombstone = userRepository.findById(userId).orElseThrow();
    assertThat(tombstone.getStatus()).isEqualTo(UserStatus.ERASED);
    assertThat(tombstone.getEmail()).isEqualTo("deleted+" + userId + "@invalid");
    assertThat(tombstone.getPasswordHash()).isNull();
    assertThat(tombstone.getFirstName()).isNull();
    assertThat(tombstone.getErasedAt()).isNotNull();
    assertThat(userRepository.findByEmailIgnoreCase(email)).isEmpty();

    SecureEmail farewell = mail("Tu cuenta fue eliminada");
    assertThat(farewell.to()).isEqualToIgnoringCase(email);
    login(email).andExpect(status().isUnauthorized());
  }

  @Test
  void lateOrRepeatedConfirmationsDoNotRestartTheSaga() throws Exception {
    Tokens tokens = registerAndLogin();
    String email = emailOf(tokens);
    UUID userId = userRepository.findByEmailIgnoreCase(email).orElseThrow().getId();
    UUID requestId = confirmDeletion(tokens, email);
    endGracePeriod(requestId);

    advanceErasure.startErasure(requestId);
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertThat(deletionRepository.findById(requestId).orElseThrow().getStatus())
                    .isEqualTo(AccountDeletionStatus.ERASED));
    clearInvocations(mailPort);

    recordModuleErasure.recordModuleErased(requestId, userId, "portfolio");
    advanceErasure.startErasure(requestId);

    AccountDeletionRequest request = deletionRepository.findById(requestId).orElseThrow();
    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.ERASED);
    assertThat(stepRepository.findByRequestId(requestId)).hasSize(3);
    Thread.sleep(500);
    verify(mailPort, org.mockito.Mockito.never()).send(org.mockito.ArgumentMatchers.any());
  }

  private UUID confirmDeletion(Tokens tokens, String email) throws Exception {
    User user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
    user.setEmailVerified(true);
    userRepository.save(user);

    mockMvc
        .perform(
            post("/api/v1/me/account/deletion")
                .header("Authorization", bearer(tokens))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        Map.of("confirmation", "ELIMINAR MI CUENTA", "locale", "es"))))
        .andExpect(status().isAccepted());
    String code = find(CODE, mail("Código para eliminar tu cuenta").text());
    mockMvc
        .perform(
            post("/api/v1/me/account/deletion/confirm")
                .header("Authorization", bearer(tokens))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}"))
        .andExpect(status().isAccepted());

    return deletionRepository.findAll().stream()
        .filter(r -> r.getUserId().equals(user.getId()))
        .map(AccountDeletionRequest::getId)
        .findFirst()
        .orElseThrow();
  }

  /** El agregado no deja mover {@code scheduledFor}; aquí se simula que pasaron los 14 días. */
  private void endGracePeriod(UUID requestId) {
    jdbc.update(
        "update account_deletion_request set scheduled_for = scheduled_for - interval '15 days',"
            + " requested_at = requested_at - interval '15 days' where id = ?",
        requestId);
  }

  private void buyBitcoin(Tokens tokens) throws Exception {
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
  }

  private org.springframework.test.web.servlet.ResultActions login(String email) throws Exception {
    return mockMvc.perform(
        post("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))));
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

  /** Otros correos (verificación del registro) llegan en paralelo: se elige por asunto. */
  private SecureEmail mail(String subject) {
    ArgumentCaptor<SecureEmail> captor = ArgumentCaptor.forClass(SecureEmail.class);
    verify(mailPort, timeout(10_000).atLeastOnce()).send(captor.capture());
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
