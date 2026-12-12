package com.mx.cryptomonitor.integration.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.integration.support.DefaultPortfolioSeeder;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.integration.support.InfraIntegrationTest;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnRateDetail;
import com.mx.cryptomonitor.marketdata.domain.model.FxRateDailyEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.FxRateDailyRepository;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/**
 * Verifica end-to-end (contexto Spring completo) que una posición de renta fija a descuento (CETES,
 * GOVERNMENT_BOND) se valúa por devengo sin proveedor de precios: el endpoint ya no responde 500 y
 * la serie devengada queda entre el costo y el valor nominal. Cubre ADR-0018 B.3.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class FixedIncomeAccrualHistoryIT extends InfraIntegrationTest {

  private static final String SYMBOL = "CETES91";
  // 100 títulos comprados a 9.80 (costo 980) con nominal 10.00 (face 1000), plazo de 90 días.
  private static final BigDecimal QUANTITY = new BigDecimal("100");
  private static final BigDecimal PRICE_PER_UNIT = new BigDecimal("9.80");
  private static final BigDecimal COST = new BigDecimal("980.00");
  private static final BigDecimal FACE = new BigDecimal("1000.00");
  // FIX fijo sembrado en fx_rate_daily: el total suma en dólares y no debe depender de Banxico.
  private static final BigDecimal USD_MXN = new BigDecimal("20.00");

  @Autowired private MockMvc mockMvc;
  @Autowired private UserRepository userRepository;
  @Autowired private TransactionRepository transactionRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private FxRateDailyRepository fxRateDailyRepository;
  // El tipo de cambio de hoy (tarjeta de balance y punto de hoy en base MXN) viene de un proveedor
  // en vivo: se fija para que el resultado no dependa de la red.
  @MockitoBean private FxRatePort fxRatePort;

  private User user;

  @DynamicPropertySource
  static void disableHistoryRateLimit(DynamicPropertyRegistry registry) {
    registry.add("security.portfolio-history-rate-limit.enabled", () -> "false");
  }

  @BeforeEach
  void setUp() {
    transactionRepository.deleteAll();
    userRepository.deleteAll();
    user =
        userRepository.saveAndFlush(
            User.builder()
                .username("cetes-" + UUID.randomUUID())
                .email("cetes-" + UUID.randomUUID() + "@example.com")
                .passwordHash("hash")
                .build());

    // Operación hace 30 días; vence en 60 (plazo 90), de modo que "hoy" cae a 1/3 del devengo.
    OffsetDateTime operation = OffsetDateTime.now(ZoneOffset.UTC).minusDays(30);
    LocalDate maturity = operation.toLocalDate().plusDays(90);
    seedUsdMxn(operation.toLocalDate().minusDays(20), LocalDate.now(ZoneOffset.UTC).plusDays(1));
    org.mockito.Mockito.when(fxRatePort.usdMxnRate()).thenReturn(java.util.Optional.of(USD_MXN));
    org.mockito.Mockito.when(fxRatePort.usdMxnRateDetail())
        .thenReturn(
            java.util.Optional.of(
                new UsdMxnRateDetail(USD_MXN, "TEST", OffsetDateTime.now(ZoneOffset.UTC))));
    transactionRepository.saveAndFlush(
        Transaction.builder()
            .user(user)
            .portfolioId(defaultPortfolio(user))
            .portfolioEntryId(UUID.randomUUID())
            .assetSymbol(SYMBOL)
            .assetType(AssetType.GOVERNMENT_BOND)
            .transactionType("BUY")
            .quantity(QUANTITY)
            .pricePerUnit(PRICE_PER_UNIT)
            .totalValue(COST)
            .faceValue(FACE)
            .maturityDate(maturity)
            .couponRate(new BigDecimal("11.0000"))
            .currency("MXN")
            .transactionDate(operation)
            .fee(BigDecimal.ZERO)
            .createdAt(operation)
            .updatedAt(operation)
            .build());
  }

  @Test
  void totalHistoryValuesGovernmentBondByAccrualInsteadOfFailing() throws Exception {
    String body =
        mockMvc
            .perform(
                get("/api/v1/me/portfolio/history")
                    .param("range", "30d")
                    .param("assetTypes", "GOVERNMENT_BOND")
                    .with(authentication(authToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    List<Object> series = JsonPath.read(body, "$.series");
    assertThat(series).isNotEmpty();

    double totalInvested =
        ((Number) JsonPath.read(body, "$.meta.returns.totalInvested")).doubleValue();
    // El total va en dólares: costo 980 MXN / 20.00 = 49.00 USD.
    assertThat(totalInvested).isEqualTo(49.0);

    double lastValue =
        ((Number) JsonPath.read(body, "$.series[" + (series.size() - 1) + "].value")).doubleValue();
    // ~1/3 devengado: (980 + (1000-980)/3) / 20 ≈ 49.33; entre costo y nominal, ya en dólares.
    assertThat(lastValue).isBetween(49.001, 49.999);
  }

  /** ADR-0044: con moneda base MXN un CETES en pesos se grafica en pesos, sin ida y vuelta. */
  @Test
  void withMxnBaseThePesoBondIsChartedInExactPesos() throws Exception {
    user.setPreferredCurrency("MXN");
    userRepository.saveAndFlush(user);

    String body =
        mockMvc
            .perform(
                get("/api/v1/me/portfolio/history")
                    .param("range", "30d")
                    .param("assetTypes", "GOVERNMENT_BOND")
                    .with(authentication(authToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat((String) JsonPath.read(body, "$.meta.currency")).isEqualTo("MXN");
    double totalInvested =
        ((Number) JsonPath.read(body, "$.meta.returns.totalInvested")).doubleValue();
    assertThat(totalInvested).isEqualTo(980.0);
    List<Object> series = JsonPath.read(body, "$.series");
    double lastValue =
        ((Number) JsonPath.read(body, "$.series[" + (series.size() - 1) + "].value")).doubleValue();
    // ~1/3 devengado: 980 + (1000-980)/3 ≈ 986.67 MXN, sin pasar por dólares.
    assertThat(lastValue).isBetween(980.01, 999.99);
  }

  @Test
  void assetHistoryEndpointServesGovernmentBondWithoutServerError() throws Exception {
    String body =
        mockMvc
            .perform(
                get("/api/v1/me/portfolio/assets/{symbol}/history", SYMBOL)
                    .param("range", "30d")
                    .with(authentication(authToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    List<Object> points = JsonPath.read(body, "$");
    assertThat(points).isNotEmpty();

    double lastValue =
        ((Number) JsonPath.read(body, "$[" + (points.size() - 1) + "].value")).doubleValue();
    // ADR-0044 F3: en la base del usuario (USD por omisión), como la gráfica total: ~1/3 devengado,
    // (980 + (1000-980)/3) / 20 ≈ 49.33 USD.
    assertThat(lastValue).isBetween(49.001, 49.999);
  }

  private void seedUsdMxn(LocalDate from, LocalDate to) {
    fxRateDailyRepository.deleteAll(
        fxRateDailyRepository.findByTickerAndRateDateBetween("USDMXN", from, to));
    List<FxRateDailyEntity> rates = new ArrayList<>();
    for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
      rates.add(FxRateDailyEntity.builder().ticker("USDMXN").rateDate(day).rate(USD_MXN).build());
    }
    fxRateDailyRepository.saveAllAndFlush(rates);
  }

  private TestingAuthenticationToken authToken() {
    TestingAuthenticationToken authentication =
        new TestingAuthenticationToken(user.getEmail(), null, "ROLE_USER");
    authentication.setAuthenticated(true);
    return authentication;
  }

  // ADR-0052: toda transacción pertenece a un portafolio. El esquema de prueba (ddl-auto) no
  // trae el NOT NULL de Flyway, así que la semilla lo asigna como lo haría un alta real.
  private UUID defaultPortfolio(User owner) {
    return DefaultPortfolioSeeder.seed(portfolioRepository, owner.getId()).getPortfolioId();
  }
}
