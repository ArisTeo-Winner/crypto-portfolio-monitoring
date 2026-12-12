package com.mx.cryptomonitor.integration.portfolio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.mx.cryptomonitor.integration.support.DefaultPortfolioSeeder;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.integration.support.InfraIntegrationTest;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.transaction.application.port.in.DividendAccrualUseCase;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/**
 * Regresión ADR-0053 F0: NVDA comprada en el SIC (XMEX, pesos) recibe un dividendo declarado en
 * dólares en Nasdaq. Antes, el registro buscaba una posición NVDA en dólares, no la encontraba y
 * creaba una vacía (cantidad 0) que el portafolio mostraba como segunda posición.
 */
@SpringBootTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class SicDividendAttachesToPesoPositionIT extends InfraIntegrationTest {

  private static final String SYMBOL = "NVDA";
  private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
  private static final LocalDate BUY_DAY = TODAY.minusDays(120);
  private static final LocalDate EX_DATE = TODAY.minusDays(30);
  private static final LocalDate PAY_DATE = TODAY.minusDays(10);

  @Autowired private UserRepository userRepository;
  @Autowired private TransactionRepository transactionRepository;
  @Autowired private PortfolioEntryRepository portfolioEntryRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private DividendAccrualUseCase dividendAccrual;

  private User user;
  private PortfolioEntry pesoPosition;

  @BeforeEach
  void setUp() {
    transactionRepository.deleteAll();
    portfolioEntryRepository.deleteAll();
    userRepository.deleteAll();
    user =
        userRepository.saveAndFlush(
            User.builder()
                .username("sic-" + UUID.randomUUID())
                .email("sic-" + UUID.randomUUID() + "@example.com")
                .passwordHash("hash")
                .build());
    UUID portfolioId =
        DefaultPortfolioSeeder.seed(portfolioRepository, user.getId()).getPortfolioId();

    pesoPosition =
        portfolioEntryRepository.saveAndFlush(
            PortfolioEntry.builder()
                .userId(user.getId())
                .portfolioId(portfolioId)
                .assetSymbol(SYMBOL)
                .assetType("STOCK")
                .positionCurrency("MXN")
                .mic("XMEX")
                .totalQuantity(new BigDecimal("2"))
                .totalInvested(new BigDecimal("6614"))
                .averagePricePerUnit(new BigDecimal("3307"))
                .updatedAt(LocalDateTime.now())
                .build());

    OffsetDateTime buyAt = BUY_DAY.atTime(16, 0).atOffset(ZoneOffset.UTC);
    transactionRepository.saveAndFlush(
        Transaction.builder()
            .user(user)
            .portfolioId(portfolioId)
            .portfolioEntryId(pesoPosition.getPortfolioEntryId())
            .assetSymbol(SYMBOL)
            .assetType(AssetType.STOCK)
            .transactionType("BUY")
            .quantity(new BigDecimal("2"))
            .pricePerUnit(new BigDecimal("3307"))
            .totalValue(new BigDecimal("6614"))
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
  void usdDividendLinksToThePesoPositionAndCreatesNoEmptyOne() {
    int credited =
        dividendAccrual.accrue(
            SYMBOL, "STOCK", EX_DATE, PAY_DATE, new BigDecimal("0.25"), "USD", "XNAS");

    assertThat(credited).isEqualTo(1);

    List<PortfolioEntry> positions =
        portfolioEntryRepository.findByUserIdAndAssetSymbol(user.getId(), SYMBOL);
    assertThat(positions).hasSize(1);
    PortfolioEntry position = positions.get(0);
    assertThat(position.getPositionCurrency()).isEqualTo("MXN");
    assertThat(position.getTotalQuantity()).isEqualByComparingTo("2");
    assertThat(position.getTotalInvested()).isEqualByComparingTo("6614");
    assertThat(portfolioEntryRepository.findAll())
        .noneMatch(entry -> entry.getTotalQuantity().signum() == 0);

    List<Transaction> dividends =
        transactionRepository.findAll().stream()
            .filter(t -> "DIVIDEND".equals(t.getTransactionType()))
            .toList();
    assertThat(dividends).hasSize(1);
    assertThat(dividends.get(0).getPortfolioEntryId())
        .isEqualTo(pesoPosition.getPortfolioEntryId());
  }
}
