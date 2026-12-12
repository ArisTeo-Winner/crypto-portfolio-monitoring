package com.mx.cryptomonitor.integration.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import reactor.core.publisher.Mono;

/**
 * Pruebas de contrato e invariantes de Portfolio Workspaces (ADR-0052 / FDRS):
 *
 * <ul>
 *   <li>CU-05 / I6: mismo instrumento en dos portafolios con costos distintos e independientes.
 *   <li>I1 / I2 / I3: Overview consolida con portfolios[] y respeta includeInOverview.
 *   <li>FDR-10 / FDR-12: venta insuficiente por portafolio -> 422 INSUFFICIENT_POSITION; PUT no
 *       cambia portafolio.
 *   <li>R8 / R10: borrado lógico + restore y protección IDOR (404).
 *   <li>FDR-15: último portafolio activo en /users/me y limpieza al eliminar.
 * </ul>
 */
@SpringBootTest(webEnvironment = WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureTestDatabase(replace = Replace.NONE)
@Transactional
@ActiveProfiles("test")
class PortfolioWorkspacesIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private UserRepository userRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private PortfolioEntryRepository portfolioEntryRepository;
  @Autowired private TransactionRepository transactionRepository;

  @MockitoBean private AssetPricePort assetPricePort;

  private User user;
  private User otherUser;

  @BeforeEach
  void setUp() {
    when(assetPricePort.getCryptoPriceAmount(anyString())).thenReturn(Mono.empty());
    when(assetPricePort.getCryptoPriceAmount("BTC"))
        .thenReturn(Mono.just(new BigDecimal("100000.00")));

    transactionRepository.deleteAll();
    portfolioEntryRepository.deleteAll();
    portfolioRepository.deleteAll();

    user =
        userRepository.saveAndFlush(
            User.builder()
                .username("ws-user-" + UUID.randomUUID())
                .email("ws-" + UUID.randomUUID() + "@example.com")
                .passwordHash("hash")
                .build());
    otherUser =
        userRepository.saveAndFlush(
            User.builder()
                .username("ws-other-" + UUID.randomUUID())
                .email("ws-other-" + UUID.randomUUID() + "@example.com")
                .passwordHash("hash")
                .build());
  }

  private TestingAuthenticationToken auth(User u) {
    TestingAuthenticationToken token =
        new TestingAuthenticationToken(u.getEmail(), "pwd", List.of(() -> "ROLE_USER"));
    token.setAuthenticated(true);
    return token;
  }

  @Test
  void sameAssetInTwoWorkspacesHasIndependentCostAndAggregatesInOverview() throws Exception {
    String tradingId = createPortfolio(user, "Trading", "key-trading");
    String longTermId = createPortfolio(user, "Largo Plazo", "key-long");

    // Compra 1 BTC a $80,000 en Trading
    buyBtc(user, tradingId, "1.0", "80000.00", "2026-06-01T10:00:00Z", "tx-buy-1");
    // Compra 2 BTC a $50,000 en Largo Plazo
    buyBtc(user, longTermId, "2.0", "50000.00", "2026-06-02T10:00:00Z", "tx-buy-2");

    // Trading tiene solo 1 BTC con avg 80,000
    mockMvc
        .perform(
            get("/api/v1/me/portfolio")
                .param("portfolioId", tradingId)
                .with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Portfolio-Scope", tradingId))
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].assetSymbol").value("BTC"))
        .andExpect(jsonPath("$[0].totalQuantity").value(1.0))
        .andExpect(jsonPath("$[0].averagePricePerUnit").value(80000.0));

    // Largo Plazo tiene 2 BTC con avg 50,000
    mockMvc
        .perform(
            get("/api/v1/me/portfolio")
                .param("portfolioId", longTermId)
                .with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Portfolio-Scope", longTermId))
        .andExpect(jsonPath("$[0].totalQuantity").value(2.0))
        .andExpect(jsonPath("$[0].averagePricePerUnit").value(50000.0));

    // Overview agrega 3 BTC con avg ponderado (180,000 / 3 = 60,000) y portfolios[] (I3)
    mockMvc
        .perform(
            get("/api/v1/me/portfolio")
                .param("portfolioId", "overview")
                .with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Portfolio-Scope", "overview"))
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].totalQuantity").value(3.0))
        .andExpect(jsonPath("$[0].averagePricePerUnit").value(60000.0))
        .andExpect(jsonPath("$[0].portfolios.length()").value(2));

    // FDR-01 + FDR-03 + I1: lista de portafolios y total Overview = 300,000
    mockMvc
        .perform(get("/api/v1/me/portfolios").with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.overview.marketValue").value(300000.0))
        .andExpect(jsonPath("$.overview.includedCount").value(2));

    // I5: excluir Trading de Overview baja Overview a 200,000 pero Trading conserva 100,000
    mockMvc
        .perform(
            patch("/api/v1/me/portfolios/{id}", tradingId)
                .with(authentication(auth(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"includeInOverview\":false}"))
        .andExpect(status().isOk());

    mockMvc
        .perform(get("/api/v1/me/portfolios").with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.overview.marketValue").value(200000.0))
        .andExpect(jsonPath("$.overview.includedCount").value(1))
        .andExpect(jsonPath("$.items[0].summary.marketValue").value(100000.0));
  }

  @Test
  void sellExceedingPortfolioBalanceReturns422AndPutCannotMovePortfolio() throws Exception {
    String p1 = createPortfolio(user, "P1", "k-p1");
    String p2 = createPortfolio(user, "P2", "k-p2");

    buyBtc(user, p1, "0.5", "60000.00", "2026-06-01T10:00:00Z", "tx-p1");
    buyBtc(user, p2, "2.0", "60000.00", "2026-06-01T10:00:00Z", "tx-p2");

    // Vender 1.0 BTC en P1 (solo tiene 0.5 aunque Overview tiene 2.5) -> 422 INSUFFICIENT_POSITION
    mockMvc
        .perform(
            post("/api/v1/me/transactions/sell")
                .with(authentication(auth(user)))
                .header("X-Idempotency-Key", "sell-fail")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "assetSymbol": "BTC",
                      "assetType": "CRYPTO",
                      "quantity": 1.0,
                      "pricePerUnit": 70000.00,
                      "transactionDate": "2026-06-05T10:00:00Z",
                      "portfolioId": "%s"
                    }
                    """
                        .formatted(p1)))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_POSITION"))
        .andExpect(jsonPath("$.extensions.available").value(0.5));

    // Listar transacciones de P1 solo devuelve la de P1
    MvcResult listRes =
        mockMvc
            .perform(
                get("/api/v1/me/transactions")
                    .param("portfolioId", p1)
                    .with(authentication(auth(user))))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Portfolio-Scope", p1))
            .andExpect(jsonPath("$.length()").value(1))
            .andReturn();
    String txId = JsonPath.read(listRes.getResponse().getContentAsString(), "$[0].transactionId");

    // FDR-12: PUT con otro portfolioId -> 400 PORTFOLIO_SCOPE_INVALID
    mockMvc
        .perform(
            put("/api/v1/me/transactions/{id}", txId)
                .with(authentication(auth(user)))
                .header("X-Idempotency-Key", "upd-move-reject")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "assetSymbol": "BTC",
                      "assetType": "CRYPTO",
                      "quantity": 0.5,
                      "pricePerUnit": 60000.00,
                      "transactionDate": "2026-06-01T10:00:00Z",
                      "portfolioId": "%s"
                    }
                    """
                        .formatted(p2)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("PORTFOLIO_SCOPE_INVALID"));
  }

  @Test
  void idorReturns404AndSoftDeleteRestoreLastActiveWork() throws Exception {
    String p1 = createPortfolio(user, "Crypto", "k-c1");
    String p2 = createPortfolio(user, "Stocks", "k-s1");

    // R10 IDOR: otro usuario pide p1 -> 404 PORTFOLIO_NOT_FOUND
    mockMvc
        .perform(get("/api/v1/me/portfolios/{id}", p1).with(authentication(auth(otherUser))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("PORTFOLIO_NOT_FOUND"));

    // FDR-15: guardar último activo y leerlo en /users/me
    mockMvc
        .perform(
            put("/api/v1/me/portfolios/last-active")
                .with(authentication(auth(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"portfolioId\":\"%s\"}".formatted(p2)))
        .andExpect(status().isNoContent());

    mockMvc
        .perform(get("/api/v1/users/me").with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.lastActivePortfolioId").value(p2));

    // Borrar p2 -> limpia lastActivePortfolioId y permite restore
    mockMvc
        .perform(delete("/api/v1/me/portfolios/{id}", p2).with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(p2));

    mockMvc
        .perform(get("/api/v1/users/me").with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.lastActivePortfolioId").doesNotExist());

    mockMvc
        .perform(post("/api/v1/me/portfolios/{id}/restore", p2).with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(p2));

    assertThat(portfolioRepository.findActiveByIdAndUser(UUID.fromString(p2), user.getId()))
        .isPresent();
  }

  /** R3b: una cuenta nueva arranca sin portafolios y leer la lista no crea ninguno. */
  @Test
  void newAccountStartsWithoutPortfoliosAndListingDoesNotCreateOne() throws Exception {
    mockMvc
        .perform(get("/api/v1/me/portfolios").with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0))
        .andExpect(jsonPath("$.total").value(0));

    assertThat(portfolioRepository.findActiveByUser(user.getId())).isEmpty();
  }

  /** R3b: sin portafolios, una compra sin portfolioId se rechaza en vez de crear uno. */
  @Test
  void buyWithoutAnyPortfolioIsRejectedAndNothingIsRecorded() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/me/transactions/buy")
                .with(authentication(auth(user)))
                .header("X-Idempotency-Key", "buy-no-portfolio")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "assetSymbol": "BTC",
                      "assetType": "CRYPTO",
                      "quantity": 1.0,
                      "pricePerUnit": 90000.00,
                      "transactionDate": "2026-06-01T10:00:00Z"
                    }
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("PORTFOLIO_REQUIRED"));

    assertThat(portfolioRepository.findActiveByUser(user.getId())).isEmpty();
    assertThat(portfolioEntryRepository.findAll())
        .noneMatch(entry -> user.getId().equals(entry.getUserId()));
    assertThat(transactionRepository.findAll())
        .noneMatch(tx -> tx.getUser() != null && user.getId().equals(tx.getUser().getId()));
  }

  /** El primer portafolio que crea el usuario queda como predeterminado y recibe las altas. */
  @Test
  void firstCreatedPortfolioBecomesDefaultAndReceivesBuysWithoutPortfolioId() throws Exception {
    String first = createPortfolio(user, "Mi portafolio", "k-first");

    assertThat(portfolioRepository.findActiveDefault(user.getId()))
        .hasValueSatisfying(p -> assertThat(p.getPortfolioId().toString()).isEqualTo(first));

    mockMvc
        .perform(
            post("/api/v1/me/transactions/buy")
                .with(authentication(auth(user)))
                .header("X-Idempotency-Key", "buy-default")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "assetSymbol": "BTC",
                      "assetType": "CRYPTO",
                      "quantity": 1.0,
                      "pricePerUnit": 90000.00,
                      "transactionDate": "2026-06-01T10:00:00Z"
                    }
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.portfolioId").value(first));
  }

  /** Con 0 portafolios la vista consolidada responde vacía, sin error. */
  @Test
  void overviewWithoutPortfoliosIsEmpty() throws Exception {
    mockMvc
        .perform(get("/api/v1/me/portfolio").with(authentication(auth(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(0));

    mockMvc
        .perform(get("/api/v1/me/portfolio/summary").with(authentication(auth(user))))
        .andExpect(status().isOk());

    assertThat(portfolioRepository.findActiveByUser(user.getId())).isEmpty();
  }

  private String createPortfolio(User owner, String name, String idempotencyKey) throws Exception {
    MvcResult res =
        mockMvc
            .perform(
                post("/api/v1/me/portfolios")
                    .with(authentication(auth(owner)))
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "name": "%s",
                          "icon": { "type": "GENERATED" },
                          "colorToken": 1
                        }
                        """
                            .formatted(name)))
            .andExpect(status().isCreated())
            .andReturn();
    return JsonPath.read(res.getResponse().getContentAsString(), "$.id");
  }

  private void buyBtc(
      User owner, String portfolioId, String qty, String price, String date, String key)
      throws Exception {
    mockMvc
        .perform(
            post("/api/v1/me/transactions/buy")
                .with(authentication(auth(owner)))
                .header("X-Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "assetSymbol": "BTC",
                      "assetType": "CRYPTO",
                      "quantity": %s,
                      "pricePerUnit": %s,
                      "transactionDate": "%s",
                      "portfolioId": "%s"
                    }
                    """
                        .formatted(qty, price, date, portfolioId)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.portfolioId").value(portfolioId));
  }
}
