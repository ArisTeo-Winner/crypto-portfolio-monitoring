package com.mx.cryptomonitor.unit.transaction.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.transaction.application.port.out.PortfolioProjectionSyncPort;
import com.mx.cryptomonitor.transaction.application.service.PositionCurrencyRepairService;
import com.mx.cryptomonitor.transaction.application.service.TransactionListingIdentityService;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

/** Posiciones en pesos que la migración de ADR-0032 D2 marcó USD. */
@ExtendWith(MockitoExtension.class)
class PositionCurrencyRepairServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID POSITION = UUID.randomUUID();

  @Mock private TransactionRepository transactionRepository;
  @Mock private PortfolioProjectionSyncPort portfolio;
  @Mock private TransactionListingIdentityService listingIdentity;

  @InjectMocks private PositionCurrencyRepairService service;

  @Test
  void positionThatOnlyExistsInAnotherCurrencyIsMislabeled() {
    when(transactionRepository.findDistinctNonDollarPositions())
        .thenReturn(List.<Object[]>of(new Object[] {USER, "USDMXN", "MXN", UUID.randomUUID()}));
    when(portfolio.resolvePortfolioEntryId(USER, "USDMXN", "MXN")).thenReturn(Optional.empty());
    when(portfolio.resolvePortfolioEntryId(USER, "USDMXN"))
        .thenReturn(Optional.of(UUID.randomUUID()));

    assertThat(service.usersWithMislabeledPositions()).containsExactly(USER);
  }

  @Test
  void positionAlreadyInItsCurrencyIsLeftAlone() {
    when(transactionRepository.findDistinctNonDollarPositions())
        .thenReturn(List.<Object[]>of(new Object[] {USER, "MELIN", "MXN", POSITION}));
    when(portfolio.resolvePortfolioEntryId(USER, "MELIN", "MXN")).thenReturn(Optional.of(POSITION));

    assertThat(service.usersWithMislabeledPositions()).isEmpty();
  }

  @Test
  void purchaseLinkedToADeletedPositionIsDetected() {
    when(transactionRepository.findDistinctNonDollarPositions())
        .thenReturn(List.<Object[]>of(new Object[] {USER, "NVDA", "MXN", UUID.randomUUID()}));
    when(portfolio.resolvePortfolioEntryId(USER, "NVDA", "MXN")).thenReturn(Optional.of(POSITION));

    assertThat(service.usersWithMislabeledPositions()).containsExactly(USER);
  }

  @Test
  void soldOutPositionIsNotMislabeled() {
    when(transactionRepository.findDistinctNonDollarPositions())
        .thenReturn(List.<Object[]>of(new Object[] {USER, "CETES91", "MXN", UUID.randomUUID()}));
    when(portfolio.resolvePortfolioEntryId(USER, "CETES91", "MXN")).thenReturn(Optional.empty());
    when(portfolio.resolvePortfolioEntryId(USER, "CETES91")).thenReturn(Optional.empty());

    assertThat(service.usersWithMislabeledPositions()).isEmpty();
  }

  @Test
  void repairRecalculatesBeforeLinkingEachPurchaseToThePositionOfItsCurrency() {
    Transaction pesos = tx("BUY", "MXN");
    Transaction dollars = tx("BUY", "USD");
    Transaction dividend = tx("DIVIDEND", "USD");
    UUID oldLink = dividend.getPortfolioEntryId();
    UUID pesoPosition = UUID.randomUUID();
    UUID dollarPosition = UUID.randomUUID();
    when(transactionRepository.findByUserIdOrderByTransactionDateAscCreatedAtAsc(USER))
        .thenReturn(List.of(pesos, dollars, dividend));
    when(portfolio.resolvePortfolioEntryId(USER, "NVDA", "MXN"))
        .thenReturn(Optional.of(pesoPosition));
    when(portfolio.resolvePortfolioEntryId(USER, "NVDA", "USD"))
        .thenReturn(Optional.of(dollarPosition));

    service.repair(USER);

    assertThat(pesos.getPortfolioEntryId()).isEqualTo(pesoPosition);
    assertThat(dollars.getPortfolioEntryId()).isEqualTo(dollarPosition);
    assertThat(dividend.getPortfolioEntryId()).isEqualTo(oldLink);
    InOrder order = inOrder(portfolio, transactionRepository, listingIdentity);
    order.verify(portfolio).reconcileUserPortfolio(USER);
    order.verify(transactionRepository).saveAll(List.of(pesos, dollars));
    order.verify(listingIdentity).refreshPosition(pesoPosition);
    verify(listingIdentity).refreshPosition(dollarPosition);
    verifyNoMoreInteractions(listingIdentity);
  }

  private static Transaction tx(String type, String currency) {
    Transaction transaction = new Transaction();
    transaction.setAssetSymbol("NVDA");
    transaction.setTransactionType(type);
    transaction.setCurrency(currency);
    transaction.setPortfolioEntryId(UUID.randomUUID());
    return transaction;
  }
}
