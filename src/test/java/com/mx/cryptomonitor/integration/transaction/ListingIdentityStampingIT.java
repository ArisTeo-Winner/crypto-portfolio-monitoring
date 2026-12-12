package com.mx.cryptomonitor.integration.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.mx.cryptomonitor.integration.support.DefaultPortfolioSeeder;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.asset.domain.model.FigiStatus;
import com.mx.cryptomonitor.asset.domain.model.SecurityListingEntity;
import com.mx.cryptomonitor.asset.domain.repository.SecurityListingRepository;
import com.mx.cryptomonitor.integration.support.InfraIntegrationTest;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.shared.event.ListingIdentityResolvedEvent;
import com.mx.cryptomonitor.transaction.application.dto.request.TransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.response.TransactionResponse;
import com.mx.cryptomonitor.transaction.application.port.out.TransactionRegistrationPort;
import com.mx.cryptomonitor.transaction.application.service.TransactionListingIdentityService;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

/**
 * Identidad del listado de punta a punta contra Postgres real (ADR-0040 F2), sin red: los
 * proveedores están apagados en el perfil de test, así que el listado resuelto se siembra o se
 * anuncia a mano. FIGIs reales de OpenFIGI, 2026-11-20.
 */
@SpringBootTest(properties = "spring.main.lazy-initialization=true")
@ActiveProfiles("test")
class ListingIdentityStampingIT extends InfraIntegrationTest {

  @Autowired private UserRepository userRepository;
  @Autowired private PortfolioRepository portfolioRepository;
  @Autowired private TransactionRegistrationPort registration;
  @Autowired private TransactionRepository transactionRepository;
  @Autowired private PortfolioEntryRepository portfolioEntryRepository;
  @Autowired private SecurityListingRepository listingRepository;
  @Autowired private ApplicationEventPublisher events;
  @Autowired private TransactionListingIdentityService listingIdentity;

  @MockitoBean private MarketDataProvider marketDataProvider;
  @MockitoBean private AssetPricePort assetPricePort;

  @Test
  void operationOfAnAlreadyResolvedListingIsStampedWhenRegistered() {
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    listingRepository.save(
        SecurityListingEntity.builder()
            .ticker("MELI")
            .compositeCode("US")
            .mic("XNAS")
            .quoteCurrency("USD")
            .compositeFigi("BBG000GQPB11")
            .shareClassFigi("BBG001SM32G3")
            .figiStatus(FigiStatus.RESOLVED)
            .source("OPENFIGI")
            .createdAt(now)
            .updatedAt(now)
            .build());
    User user = persistUser();

    TransactionResponse response =
        registration.registerTransaction(user.getId(), buy("MELI", "USD"));

    Transaction saved = transactionRepository.findById(response.transactionId()).orElseThrow();
    assertThat(saved.getCompositeFigi()).isEqualTo("BBG000GQPB11");
    assertThat(saved.getShareClassFigi()).isEqualTo("BBG001SM32G3");
    assertThat(saved.getMic()).isEqualTo("XNAS");
    assertThat(saved.getQuoteCurrency()).isEqualTo("USD");
  }

  @Test
  void announcedListingStampsPendingOperationsAndTheirPosition() {
    User user = persistUser();
    TransactionResponse response =
        registration.registerTransaction(user.getId(), buy("NVDA", "MXN"));

    Transaction pending = transactionRepository.findById(response.transactionId()).orElseThrow();
    assertThat(pending.getCompositeFigi()).isNull();
    assertThat(pending.getMic()).isEqualTo("XMEX");
    assertThat(pending.getQuoteCurrency()).isEqualTo("MXN");
    assertThat(listingIdentity.requestMissing()).isPositive();

    events.publishEvent(
        new ListingIdentityResolvedEvent(
            "NVDA", "MM", "XMEX", "MXN", "BBG001J8W9Z6", "BBG001S5TZJ6"));

    Transaction stamped = transactionRepository.findById(response.transactionId()).orElseThrow();
    assertThat(stamped.getCompositeFigi()).isEqualTo("BBG001J8W9Z6");
    assertThat(stamped.getShareClassFigi()).isEqualTo("BBG001S5TZJ6");

    PortfolioEntry position =
        portfolioEntryRepository.findById(stamped.getPortfolioEntryId()).orElseThrow();
    assertThat(position.getCompositeFigi()).isEqualTo("BBG001J8W9Z6");
    assertThat(position.getShareClassFigi()).isEqualTo("BBG001S5TZJ6");
    assertThat(position.getMic()).isEqualTo("XMEX");
    assertThat(position.getQuoteCurrency()).isEqualTo("MXN");
  }

  @Test
  void announcementOfAnotherMarketDoesNotTouchTheOperation() {
    User user = persistUser();
    TransactionResponse response =
        registration.registerTransaction(user.getId(), buy("AMD", "MXN"));

    events.publishEvent(
        new ListingIdentityResolvedEvent(
            "AMD", "US", "XNAS", "USD", "BBG000BBQCY0", "BBG001S5NBW1"));

    Transaction untouched = transactionRepository.findById(response.transactionId()).orElseThrow();
    assertThat(untouched.getCompositeFigi()).isNull();
    assertThat(untouched.getMic()).isEqualTo("XMEX");
  }

  private User persistUser() {
    String email = "listing-" + UUID.randomUUID() + "@example.com";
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

  private static TransactionRequest buy(String symbol, String currency) {
    return new TransactionRequest(
        symbol,
        AssetType.STOCK,
        "BUY",
        BigDecimal.ONE,
        new BigDecimal("100"),
        new BigDecimal("100"),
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
