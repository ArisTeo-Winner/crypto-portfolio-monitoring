package com.mx.cryptomonitor.integration.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnRateDetail;
import com.mx.cryptomonitor.marketdata.domain.model.FxRateDailyEntity;
import com.mx.cryptomonitor.marketdata.domain.repository.FxRateDailyRepository;
import com.mx.cryptomonitor.portfolio.application.port.out.MarketPriceHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.PriceSource;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.QuotedPrice;
import com.mx.cryptomonitor.portfolio.application.service.DailyPriceHistoryStore;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.portfolio.application.service.PriceListing;
import com.mx.cryptomonitor.portfolio.domain.model.ChartResolution;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.SettledAmountSource;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/**
 * ADR-0046 F1, de punta a punta: transacciones reales en Postgres, endpoint con seguridad y moneda
 * base del usuario. Las fuentes externas (calendario, cierres, velas, precio en vivo, tipo de
 * cambio de hoy) se fijan para que el resultado no dependa del día ni de la red.
 *
 * <p>Usuario con base MXN y tres posiciones:
 *
 * <ul>
 *   <li>AWK (EUA, USD): 2,000 de antes; el último día compra 100 más con neto del comprobante
 *       (ADR-0045) y cobra un dividendo;
 *   <li>MELIN (BMV, MXN): 10 títulos, sin tipo de cambio de por medio;
 *   <li>BTC (cripto, USD): 0.5, contra las 00:00 UTC y con precio en vivo.
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class DailySummaryIT extends InfraIntegrationTest {

  private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
  // Última sesión terminada de las dos bolsas y la anterior a ella.
  private static final LocalDate LAST_SESSION = TODAY.minusDays(1);
  private static final LocalDate PREVIOUS_SESSION = TODAY.minusDays(2);
  // FIX de los días anteriores; hoy el tipo de cambio en vivo es otro.
  private static final BigDecimal FIX = new BigDecimal("18.50");
  private static final BigDecimal TODAY_RATE = new BigDecimal("18.40");

  @Autowired private MockMvc mockMvc;
  @Autowired private UserRepository userRepository;
  @Autowired private TransactionRepository transactionRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private FxRateDailyRepository fxRateDailyRepository;

  @MockitoBean private FxRatePort fxRatePort;
  @MockitoBean private TradingSessionQueryPort sessions;
  @MockitoBean private DailyPriceHistoryStore dailyPriceStore;
  @MockitoBean private MarketPriceHistoryPort marketPriceHistoryPort;
  @MockitoBean private CurrentAssetPriceResolver livePrices;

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
                .username("daily-" + UUID.randomUUID())
                .email("daily-" + UUID.randomUUID() + "@example.com")
                .passwordHash("hash")
                .build());
    user.setPreferredCurrency("MXN");
    user = userRepository.saveAndFlush(user);

    seedFix(TODAY.minusDays(30), TODAY.plusDays(1));
    when(fxRatePort.usdMxnRate()).thenReturn(Optional.of(TODAY_RATE));
    when(fxRatePort.usdMxnRateDetail())
        .thenReturn(
            Optional.of(
                new UsdMxnRateDetail(TODAY_RATE, "TEST", OffsetDateTime.now(ZoneOffset.UTC))));

    // Las dos bolsas cerradas: se muestra la última sesión contra la anterior.
    for (String market : List.of("US", "MX")) {
      when(sessions.tradingToday(market)).thenReturn(Optional.empty());
      when(sessions.isOpenNow(market)).thenReturn(false);
      when(sessions.lastCompletedSession(market)).thenReturn(Optional.of(LAST_SESSION));
      when(sessions.previousSession(market, LAST_SESSION))
          .thenReturn(Optional.of(PREVIOUS_SESSION));
    }
    when(dailyPriceStore.series(any(PriceListing.class), eq(PREVIOUS_SESSION)))
        .thenAnswer(
            invocation -> {
              PriceListing listing = invocation.getArgument(0);
              return switch (listing.symbol()) {
                case "AWK" -> closes("81.35", "80.80");
                case "MELIN" -> closes("31000", "31500");
                default -> List.of();
              };
            });
    when(marketPriceHistoryPort.getPriceHistory(
            eq(com.mx.cryptomonitor.portfolio.domain.model.AssetType.CRYPTO),
            eq("BTC"),
            any(ChartResolution.class)))
        .thenReturn(List.of(point(TODAY.minusDays(1), "90000")));
    when(livePrices.currentQuote(eq("BTC"), anyString(), any(), any()))
        .thenReturn(
            Optional.of(new QuotedPrice(new BigDecimal("91000"), "USD", PriceSource.MARKET)));

    OffsetDateTime longAgo = TODAY.minusDays(12).atStartOfDay().atOffset(ZoneOffset.UTC);
    OffsetDateTime lastSession = LAST_SESSION.atStartOfDay().atOffset(ZoneOffset.UTC);
    save(trade("AWK", AssetType.STOCK, "2000", "70", "USD", null, longAgo));
    save(trade("MELIN", AssetType.STOCK, "10", "30000", "MXN", "XMEX", longAgo));
    save(trade("BTC", AssetType.CRYPTO, "0.5", "80000", "USD", null, longAgo));

    // Compra del día con neto del comprobante: 100 × 80.50 = 8,050.00 + 1.00 de comisión.
    Transaction awkToday = trade("AWK", AssetType.STOCK, "100", "80.50", "USD", null, lastSession);
    awkToday.applySettlement(
        new BigDecimal("8051.00"), null, SettledAmountSource.BROKER_DOCUMENT, null);
    save(awkToday);

    // Dividendo del día: 50.00 brutos, 42.50 netos según el comprobante.
    Transaction dividend = trade("AWK", AssetType.STOCK, "0", "0", "USD", null, lastSession);
    dividend.setTransactionType("DIVIDEND");
    dividend.setTotalValue(new BigDecimal("50.00"));
    dividend.applySettlement(new BigDecimal("42.50"), null, SettledAmountSource.USER_ENTERED, null);
    save(dividend);
  }

  @Test
  void explainsTheDayInPesosAndEveryCentAddsUp() throws Exception {
    String body = summary();

    assertThat((String) JsonPath.read(body, "$.presentation.displayCurrency")).isEqualTo("MXN");
    assertThat((String) JsonPath.read(body, "$.status")).isEqualTo("LIVE"); // BTC en vivo
    assertThat((Boolean) JsonPath.read(body, "$.complete")).isTrue();

    // AWK: 2,000 × (80.80 − 81.35) = −1,100 USD × 18.40; el peso más fuerte quita 162,700 × 0.10.
    assertThat(row(body, "AWK", "valuePrevious")).isEqualByComparingTo("3009950.00");
    assertThat(row(body, "AWK", "valueCurrent")).isEqualByComparingTo("3122112.00");
    assertThat(row(body, "AWK", "purchases")).isEqualByComparingTo("148138.40");
    assertThat(row(body, "AWK", "priceMove")).isEqualByComparingTo("-20240.00");
    assertThat(row(body, "AWK", "tradingResult")).isEqualByComparingTo("552.00");
    assertThat(row(body, "AWK", "commissions")).isEqualByComparingTo("18.40");
    assertThat(row(body, "AWK", "fxEffect")).isEqualByComparingTo("-16270.00");
    assertThat(row(body, "AWK", "dividendsReceived")).isEqualByComparingTo("782.00");

    // MELIN cotiza en pesos: sin efecto cambiario.
    assertThat(row(body, "MELIN", "priceMove")).isEqualByComparingTo("5000.00");
    assertThat(row(body, "MELIN", "fxEffect")).isEqualByComparingTo("0.00");

    // BTC: vela del día anterior (00:00 UTC de hoy) contra el precio en vivo.
    List<String> btcReference =
        JsonPath.read(body, "$.groups[*].rows[?(@.symbol=='BTC')].reference.kind");
    assertThat(btcReference).containsExactly("UTC_MIDNIGHT");
    assertThat(row(body, "BTC", "pricePrevious")).isEqualByComparingTo("90000");
    assertThat(row(body, "BTC", "priceMove")).isEqualByComparingTo("9200.00");
    assertThat(row(body, "BTC", "fxEffect")).isEqualByComparingTo("-4500.00");

    // Totales = suma de renglones, y la cascada cierra al centavo.
    BigDecimal previous = total(body, "previousValue");
    BigDecimal current = total(body, "currentValue");
    assertThat(previous).isEqualByComparingTo("4152450.00");
    assertThat(current).isEqualByComparingTo("4274312.00");
    assertThat(total(body, "fxEffect")).isEqualByComparingTo("-20770.00");
    assertThat(total(body, "dividendsReceived")).isEqualByComparingTo("782.00");
    assertThat(total(body, "dayGain")).isEqualByComparingTo("-25494.40");
    BigDecimal cascade =
        previous
            .add(total(body, "purchases"))
            .subtract(total(body, "sales"))
            .add(total(body, "priceMove"))
            .add(total(body, "tradingResult"))
            .subtract(total(body, "commissions"))
            .add(total(body, "accruedInterest"))
            .add(total(body, "fxEffect"))
            .add(total(body, "other"));
    assertThat(cascade).isEqualByComparingTo(current);
  }

  @Test
  void aMissingPreviousCloseLeavesThePositionOutAndSaysSo() throws Exception {
    when(dailyPriceStore.series(any(PriceListing.class), eq(PREVIOUS_SESSION)))
        .thenAnswer(
            invocation -> {
              PriceListing listing = invocation.getArgument(0);
              // MELIN sin cierre de la sesión anterior.
              return "AWK".equals(listing.symbol())
                  ? closes("81.35", "80.80")
                  : List.of(point(LAST_SESSION, "31500"));
            });

    String body = summary();

    assertThat((Boolean) JsonPath.read(body, "$.complete")).isFalse();
    List<String> missing = JsonPath.read(body, "$.missingPreviousClose");
    assertThat(missing).containsExactly("MELIN");
    List<Object> melinChange =
        JsonPath.read(body, "$.groups[*].rows[?(@.symbol=='MELIN')].dayChange");
    assertThat(melinChange).containsExactly((Object) null);
    // El total ya no incluye a MELIN: 3,009,950 + 832,500.
    assertThat(total(body, "previousValue")).isEqualByComparingTo("3842450.00");
  }

  @Test
  void requiresAnAuthenticatedUser() throws Exception {
    mockMvc.perform(get("/api/v1/me/portfolio/daily-summary")).andExpect(status().isUnauthorized());
  }

  private String summary() throws Exception {
    return mockMvc
        .perform(get("/api/v1/me/portfolio/daily-summary").with(authentication(authToken())))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private static BigDecimal row(String body, String symbol, String field) {
    List<Object> values =
        JsonPath.read(body, "$.groups[*].rows[?(@.symbol=='" + symbol + "')]." + field);
    assertThat(values).hasSize(1);
    return new BigDecimal(String.valueOf(values.getFirst()));
  }

  private static BigDecimal total(String body, String field) {
    Object value = JsonPath.read(body, "$.totals." + field);
    return new BigDecimal(String.valueOf(value));
  }

  private static List<PricePoint> closes(String previous, String last) {
    return List.of(point(PREVIOUS_SESSION, previous), point(LAST_SESSION, last));
  }

  private static PricePoint point(LocalDate date, String price) {
    return new PricePoint(date.atStartOfDay().toInstant(ZoneOffset.UTC), new BigDecimal(price));
  }

  private Transaction trade(
      String symbol,
      AssetType type,
      String quantity,
      String price,
      String currency,
      String mic,
      OffsetDateTime date) {
    BigDecimal qty = new BigDecimal(quantity);
    BigDecimal unit = new BigDecimal(price);
    return Transaction.builder()
        .user(user)
        .portfolioId(defaultPortfolio(user))
        .portfolioEntryId(UUID.randomUUID())
        .assetSymbol(symbol)
        .assetType(type)
        .transactionType("BUY")
        .quantity(qty)
        .pricePerUnit(unit)
        .totalValue(qty.multiply(unit))
        .fee(BigDecimal.ZERO)
        .currency(currency)
        .mic(mic)
        .transactionDate(date)
        .createdAt(date)
        .updatedAt(date)
        .build();
  }

  private void save(Transaction transaction) {
    transactionRepository.saveAndFlush(transaction);
  }

  private void seedFix(LocalDate from, LocalDate to) {
    fxRateDailyRepository.deleteAll(
        fxRateDailyRepository.findByTickerAndRateDateBetween("USDMXN", from, to));
    List<FxRateDailyEntity> rates = new ArrayList<>();
    for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
      rates.add(FxRateDailyEntity.builder().ticker("USDMXN").rateDate(day).rate(FIX).build());
    }
    fxRateDailyRepository.saveAllAndFlush(rates);
  }

  private TestingAuthenticationToken authToken() {
    TestingAuthenticationToken token =
        new TestingAuthenticationToken(user.getEmail(), null, "ROLE_USER");
    token.setAuthenticated(true);
    return token;
  }

  // ADR-0052: toda transacción pertenece a un portafolio. El esquema de prueba (ddl-auto) no
  // trae el NOT NULL de Flyway, así que la semilla lo asigna como lo haría un alta real.
  private UUID defaultPortfolio(User owner) {
    return DefaultPortfolioSeeder.seed(portfolioRepository, owner.getId()).getPortfolioId();
  }
}
