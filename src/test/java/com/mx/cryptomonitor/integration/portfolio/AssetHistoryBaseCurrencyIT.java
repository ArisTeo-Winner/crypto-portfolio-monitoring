package com.mx.cryptomonitor.integration.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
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
import com.mx.cryptomonitor.portfolio.application.service.DailyPriceHistoryStore;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/**
 * ADR-0044 F3 de punta a punta: la gráfica de un activo va en la moneda base del usuario. Una
 * acción de la BMV (BIMBOA, cotiza en pesos) con un usuario de base USD se grafica en dólares, cada
 * día con su FIX; con base MXN, en pesos tal cual. {@code meta.currency} dice la moneda de los
 * valores.
 *
 * <p>El FIX se siembra en {@code fx_rate_daily} (Postgres real) con dos tasas distintas, para que
 * una conversión con un solo tipo de cambio para toda la serie no pase la prueba. Solo se simulan
 * el almacén de cierres (sin proveedores externos) y el tipo de cambio de hoy.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class AssetHistoryBaseCurrencyIT extends InfraIntegrationTest {

  private static final String SYMBOL = "BIMBOA";
  private static final String ENVELOPE = "application/vnd.portfolio.v2+json";
  private static final BigDecimal QUANTITY = new BigDecimal("15");
  private static final BigDecimal BUY_PRICE_MXN = new BigDecimal("59.18");
  // Dos FIX distintos: 18.50 hasta antes del día D2 y 20.00 desde D2.
  private static final BigDecimal EARLY_FIX = new BigDecimal("18.50");
  private static final BigDecimal LATE_FIX = new BigDecimal("20.00");

  private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
  private static final LocalDate BUY_DAY = TODAY.minusDays(40);
  private static final LocalDate D1 = TODAY.minusDays(10);
  private static final LocalDate D2 = TODAY.minusDays(3);

  @Autowired private MockMvc mockMvc;
  @Autowired private UserRepository userRepository;
  @Autowired private TransactionRepository transactionRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private FxRateDailyRepository fxRateDailyRepository;

  // Cierres de la BMV sin proveedores externos: el tema de la prueba es la conversión.
  @MockitoBean private DailyPriceHistoryStore dailyPriceStore;
  // Tipo de cambio de hoy (tarjetas y contexto de presentación), fijo para no depender de la red.
  @MockitoBean private FxRatePort fxRatePort;

  private User user;

  @DynamicPropertySource
  static void disableHistoryRateLimit(DynamicPropertyRegistry registry) {
    registry.add("security.portfolio-history-rate-limit.enabled", () -> "false");
    registry.add("security.me-read-rate-limit.enabled", () -> "false");
    registry.add("security.me-write-rate-limit.enabled", () -> "false");
  }

  @BeforeEach
  void setUp() {
    transactionRepository.deleteAll();
    userRepository.deleteAll();
    user =
        userRepository.saveAndFlush(
            User.builder()
                .username("base-" + UUID.randomUUID())
                .email("base-" + UUID.randomUUID() + "@example.com")
                .passwordHash("hash")
                .build());

    seedFix(BUY_DAY.minusDays(5), D2.minusDays(1), EARLY_FIX);
    seedFix(D2, TODAY.plusDays(1), LATE_FIX);
    when(fxRatePort.usdMxnRate()).thenReturn(Optional.of(LATE_FIX));
    when(fxRatePort.usdMxnRateDetail())
        .thenReturn(
            Optional.of(
                new UsdMxnRateDetail(LATE_FIX, "TEST", OffsetDateTime.now(ZoneOffset.UTC))));

    // Cierres de BIMBOA en pesos, como los guarda el almacén para la BMV.
    when(dailyPriceStore.series(any(), any()))
        .thenReturn(
            List.of(
                new PricePoint(startOf(D1), new BigDecimal("58.87")),
                new PricePoint(startOf(D2), new BigDecimal("60.00"))));

    OffsetDateTime buyAt = BUY_DAY.atTime(20, 0).atOffset(ZoneOffset.UTC);
    transactionRepository.saveAndFlush(
        Transaction.builder()
            .user(user)
            .portfolioId(defaultPortfolio(user))
            .portfolioEntryId(UUID.randomUUID())
            .assetSymbol(SYMBOL)
            .assetType(AssetType.STOCK)
            .transactionType("BUY")
            .quantity(QUANTITY)
            .pricePerUnit(BUY_PRICE_MXN)
            .totalValue(QUANTITY.multiply(BUY_PRICE_MXN))
            .currency("MXN")
            .exchange("BMV")
            .mic("XMEX")
            .transactionDate(buyAt)
            .fee(BigDecimal.ZERO)
            .createdAt(buyAt)
            .updatedAt(buyAt)
            .build());
  }

  @Test
  void withAUsdBaseTheBmvChartIsInDollarsWithEachDaysFix() throws Exception {
    preferredCurrency("USD");

    String body = assetHistory(ENVELOPE);

    assertThat((String) JsonPath.read(body, "$.meta.currency")).isEqualTo("USD");
    assertThat((String) JsonPath.read(body, "$.meta.valueKind")).isEqualTo("POSITION_VALUE");
    // D1: 15 × 58.87 / 18.50 = 47.73. D2: 15 × 60.00 / 20.00 = 45.00. Con un solo tipo de cambio
    // (20.00) D1 daría 44.15: la prueba distingue la conversión por día.
    assertThat(values(body)).containsExactly(47.73, 45.00);
    // La compra se hizo a 59.18 MXN con FIX 18.50: 3.19891892 USD.
    assertThat(((Number) JsonPath.read(body, "$.markers[0].price")).doubleValue())
        .isEqualTo(3.19891892);
  }

  @Test
  void withAMxnBaseTheBmvChartIsInExactPesos() throws Exception {
    preferredCurrency("MXN");

    String body = assetHistory(ENVELOPE);

    assertThat((String) JsonPath.read(body, "$.meta.currency")).isEqualTo("MXN");
    // Sin ida y vuelta por dólares: 15 × 58.87 y 15 × 60.00.
    assertThat(values(body)).containsExactly(883.05, 900.00);
    assertThat(((Number) JsonPath.read(body, "$.markers[0].price")).doubleValue()).isEqualTo(59.18);
  }

  @Test
  void theCurrencyOfTheChartFollowsTheProfileWhenItChanges() throws Exception {
    preferredCurrency("MXN");
    assertThat((String) JsonPath.read(assetHistory(ENVELOPE), "$.meta.currency")).isEqualTo("MXN");

    preferredCurrency("USD");
    String body = assetHistory(ENVELOPE);

    assertThat((String) JsonPath.read(body, "$.meta.currency")).isEqualTo("USD");
    assertThat(values(body)).containsExactly(47.73, 45.00);
  }

  @Test
  void withoutTheV2AcceptTheArrayIsAlsoInTheBaseCurrency() throws Exception {
    preferredCurrency("USD");

    String body = assetHistory(null);

    // El arreglo sin envoltorio (el que pinta hoy el frontend) también va en la base del perfil: el
    // header solo elige la forma, no la moneda. Antes devolvía 883.05 y 900.00 MXN.
    List<Number> plain = JsonPath.read(body, "$[*].value");
    assertThat(plain.stream().map(Number::doubleValue).toList()).containsExactly(47.73, 45.00);
  }

  /**
   * El flujo del usuario de punta a punta: la moneda se elige en el perfil por la API, {@code
   * /users/me} la reporta, y la gráfica del activo (solo con Authorization, sin headers de moneda)
   * trae sus {@code value} en esa misma moneda.
   */
  @ParameterizedTest(name = "perfil en {0}")
  @CsvSource({"USD, 47.73, 45.00, 883.05, 900.00", "MXN, 883.05, 900.00, 47.73, 45.00"})
  void theChartValuesAreInThePreferredCurrencyThatUsersMeReports(
      String currency,
      double firstValue,
      double secondValue,
      double otherCurrencyFirst,
      double otherCurrencySecond)
      throws Exception {
    // 1. El usuario elige su moneda en el perfil, como lo hace el frontend.
    mockMvc
        .perform(
            put("/api/v1/users/me")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"preferredCurrency\":\"" + currency + "\"}")
                .with(authentication(authToken())))
        .andExpect(status().isOk());

    // 2. /users/me reporta esa moneda.
    String profile =
        mockMvc
            .perform(get("/api/v1/users/me").with(authentication(authToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String preferred = JsonPath.read(profile, "$.preferredCurrency");
    assertThat(preferred).isEqualTo(currency);

    // 3. La gráfica, solo con Authorization: cada value en esa moneda (FIX de su día).
    String body = assetHistory(null);
    List<Number> raw = JsonPath.read(body, "$[*].value");
    List<Double> values = raw.stream().map(Number::doubleValue).toList();
    assertThat(values)
        .as("los value deben estar en %s, la moneda que reporta /users/me", preferred)
        .containsExactly(firstValue, secondValue)
        .doesNotContain(otherCurrencyFirst, otherCurrencySecond);

    // 4. Con el envoltorio v2, la moneda declarada es la misma que reporta /users/me.
    assertThat((String) JsonPath.read(assetHistory(ENVELOPE), "$.meta.currency"))
        .isEqualTo(preferred);
  }

  private String assetHistory(String accept) throws Exception {
    var request =
        get("/api/v1/me/portfolio/assets/{symbol}/history", SYMBOL)
            .param("range", "3M")
            .with(authentication(authToken()));
    if (accept != null) {
      request = request.header("Accept", accept);
    }
    return mockMvc
        .perform(request)
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private static List<Double> values(String body) {
    List<Number> values = JsonPath.read(body, "$.series[*].value");
    return values.stream().map(Number::doubleValue).toList();
  }

  private void preferredCurrency(String currency) {
    user.setPreferredCurrency(currency);
    user = userRepository.saveAndFlush(user);
  }

  private void seedFix(LocalDate from, LocalDate to, BigDecimal rate) {
    fxRateDailyRepository.deleteAll(
        fxRateDailyRepository.findByTickerAndRateDateBetween("USDMXN", from, to));
    List<FxRateDailyEntity> rates = new ArrayList<>();
    for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
      rates.add(FxRateDailyEntity.builder().ticker("USDMXN").rateDate(day).rate(rate).build());
    }
    fxRateDailyRepository.saveAllAndFlush(rates);
  }

  private static java.time.Instant startOf(LocalDate day) {
    return day.atStartOfDay().toInstant(ZoneOffset.UTC);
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
