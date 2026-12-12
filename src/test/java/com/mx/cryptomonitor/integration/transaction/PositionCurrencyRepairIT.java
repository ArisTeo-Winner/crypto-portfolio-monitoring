package com.mx.cryptomonitor.integration.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.mx.cryptomonitor.integration.support.DefaultPortfolioSeeder;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.integration.support.InfraIntegrationTest;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.transaction.application.dto.request.TransactionRequest;
import com.mx.cryptomonitor.transaction.application.port.in.PositionCurrencyRepairUseCase;
import com.mx.cryptomonitor.transaction.application.port.out.TransactionRegistrationPort;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/** Corrección de posiciones en pesos marcadas USD, contra Postgres real (ADR-0032 D2). */
@SpringBootTest(properties = "spring.main.lazy-initialization=true")
@ActiveProfiles("test")
class PositionCurrencyRepairIT extends InfraIntegrationTest {

  @Autowired private UserRepository userRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private TransactionRegistrationPort registration;
  @Autowired private TransactionRepository transactionRepository;
  @Autowired private PortfolioEntryRepository portfolioEntryRepository;
  @Autowired private PositionCurrencyRepairUseCase repair;
  @Autowired private JdbcTemplate jdbc;

  @MockitoBean private MarketDataProvider marketDataProvider;
  @MockitoBean private AssetPricePort assetPricePort;

  @Test
  void pesoPositionMarkedAsDollarsIsCorrectedKeepingItsIdAndItsOperations() {
    User user = persistUser();
    registration.registerTransaction(user.getId(), buy("USDMXN", AssetType.FOREX, "121", "MXN"));
    UUID id = onlyEntry(user).getPortfolioEntryId();
    jdbc.update(
        "UPDATE portfolio_entry SET position_currency = 'USD', current_value = 121,"
            + " total_profit_loss = -2194.99 WHERE portfolio_entry_id = ?",
        id);

    assertThat(repair.usersWithMislabeledPositions()).contains(user.getId());
    repair.repair(user.getId());

    PortfolioEntry fixed = onlyEntry(user);
    assertThat(fixed.getPortfolioEntryId()).isEqualTo(id);
    assertThat(fixed.getPositionCurrency()).isEqualTo("MXN");
    assertThat(fixed.getTotalInvested()).isEqualByComparingTo("2299.00");
    assertThat(
            transactionRepository
                .findByUserIdOrderByTransactionDateAscCreatedAtAsc(user.getId())
                .getFirst()
                .getPortfolioEntryId())
        .isEqualTo(id);
    assertThat(repair.usersWithMislabeledPositions()).doesNotContain(user.getId());
  }

  @Test
  void purchasesInBothCurrenciesMixedInOneRowAreSplitAndRelinked() {
    User user = persistUser();
    registration.registerTransaction(user.getId(), buy("NVDA", AssetType.STOCK, "2", "MXN"));
    registration.registerTransaction(user.getId(), buy("NVDA", AssetType.STOCK, "1", "USD"));
    UUID dollars = entry(user, "USD").getPortfolioEntryId();
    // Así las dejaba el motor anterior: una sola fila con las dos compras.
    jdbc.update(
        "DELETE FROM portfolio_entry WHERE user_id = ? AND position_currency = 'MXN'",
        user.getId());
    jdbc.update(
        "UPDATE portfolio_entry SET total_quantity = 3 WHERE portfolio_entry_id = ?", dollars);
    jdbc.update(
        "UPDATE transaction SET portfolio_entry_id = ? WHERE user_id = ?", dollars, user.getId());

    assertThat(repair.usersWithMislabeledPositions()).contains(user.getId());
    repair.repair(user.getId());

    PortfolioEntry pesos = entry(user, "MXN");
    assertThat(pesos.getTotalQuantity()).isEqualByComparingTo("2");
    assertThat(pesos.getMic()).isNull();
    assertThat(entry(user, "USD").getPortfolioEntryId()).isEqualTo(dollars);
    assertThat(entry(user, "USD").getTotalQuantity()).isEqualByComparingTo("1");
    for (Transaction transaction :
        transactionRepository.findByUserIdOrderByTransactionDateAscCreatedAtAsc(user.getId())) {
      assertThat(transaction.getPortfolioEntryId())
          .isEqualTo(
              "MXN".equals(transaction.getCurrency()) ? pesos.getPortfolioEntryId() : dollars);
    }
    assertThat(repair.usersWithMislabeledPositions()).doesNotContain(user.getId());
  }

  private PortfolioEntry entry(User user, String currency) {
    return portfolioEntryRepository
        .findByUserIdAndAssetSymbolAndPositionCurrency(user.getId(), "NVDA", currency)
        .orElseThrow();
  }

  private PortfolioEntry onlyEntry(User user) {
    List<PortfolioEntry> entries = portfolioEntryRepository.findByUserId(user.getId());
    assertThat(entries).hasSize(1);
    return entries.getFirst();
  }

  private User persistUser() {
    String email = "repair-" + UUID.randomUUID() + "@example.com";
    User user = new User();
    user.setUsername(email.substring(0, email.indexOf('@')));
    user.setEmail(email);
    user.setPasswordHash("not-used");
    user.setActive(true);
    user.setRoles(new ArrayList<>());
    User saved = userRepository.save(user);
    DefaultPortfolioSeeder.seed(portfolioRepository, saved.getId());
    return saved;
  }

  private static TransactionRequest buy(
      String symbol, AssetType type, String quantity, String currency) {
    BigDecimal price = new BigDecimal("19");
    return new TransactionRequest(
        symbol,
        type,
        "BUY",
        new BigDecimal(quantity),
        price,
        price.multiply(new BigDecimal(quantity)),
        OffsetDateTime.now(ZoneOffset.UTC),
        BigDecimal.ZERO,
        null,
        null,
        null,
        null,
        "GBM",
        currency,
        null,
        null,
        null,
        Boolean.FALSE);
  }
}
