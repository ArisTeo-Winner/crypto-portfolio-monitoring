package com.mx.cryptomonitor.unit.transaction.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.mx.cryptomonitor.ratebook.api.RateAppliedEvent;
import com.mx.cryptomonitor.transaction.application.service.RateStampService;
import com.mx.cryptomonitor.transaction.domain.model.DividendDetail;
import com.mx.cryptomonitor.transaction.domain.model.RateStamp;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.DividendDetailRepository;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

/** ADR-0047 D6: el sello y el aviso de uso salen juntos, una vez por regla. */
@ExtendWith(MockitoExtension.class)
class RateStampServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID TX = UUID.randomUUID();
  private static final UUID FEES = UUID.randomUUID();
  private static final UUID TAX = UUID.randomUUID();
  private static final LocalDate DAY = LocalDate.of(2026, 12, 3);

  @Mock private TransactionRepository transactions;
  @Mock private DividendDetailRepository dividends;
  @Mock private ApplicationEventPublisher events;

  private RateStampService service;

  @BeforeEach
  void setUp() {
    service =
        new RateStampService(
            transactions,
            dividends,
            events,
            Clock.fixed(Instant.parse("2026-12-03T18:00:00Z"), ZoneOffset.UTC));
  }

  @Test
  void stampingAnOperationSavesTheRatesAndPublishesOneEventPerRule() {
    Transaction transaction = new Transaction();
    when(transactions.findByTransactionIdAndUserId(TX, USER)).thenReturn(Optional.of(transaction));
    RateStamp stamp =
        new RateStamp(
            new BigDecimal("0.0020"),
            new BigDecimal("0.16"),
            FEES,
            TAX,
            List.of(
                new RateStamp.AppliedRule(FEES, "FEE:tier2"),
                new RateStamp.AppliedRule(TAX, "TAX:VAT"),
                new RateStamp.AppliedRule(TAX, "TAX:VAT")),
            DAY);

    service.stampTransaction(USER, TX, stamp);

    assertThat(transaction.getAppliedCommissionRate()).isEqualByComparingTo("0.0020");
    assertThat(transaction.getAppliedFeePublicationId()).isEqualTo(FEES);
    assertThat(transaction.getAppliedTaxPublicationId()).isEqualTo(TAX);
    verify(transactions).save(transaction);
    ArgumentCaptor<RateAppliedEvent> published = ArgumentCaptor.forClass(RateAppliedEvent.class);
    verify(events, times(2)).publishEvent(published.capture());
    assertThat(published.getAllValues())
        .extracting(RateAppliedEvent::ruleKey)
        .containsExactly("FEE:tier2", "TAX:VAT");
    assertThat(published.getAllValues()).allMatch(e -> e.appliedOn().equals(DAY));
  }

  @Test
  void aStampWithoutPublishedRulesDoesNotPublishUsage() {
    Transaction transaction = new Transaction();
    when(transactions.findByTransactionIdAndUserId(TX, USER)).thenReturn(Optional.of(transaction));

    service.stampTransaction(
        USER, TX, new RateStamp(new BigDecimal("0.0020"), null, null, null, List.of(), DAY));

    assertThat(transaction.getAppliedCommissionRate()).isEqualByComparingTo("0.0020");
    verify(events, never()).publishEvent(any(Object.class));
  }

  @Test
  void restampingADividendWithTheSameRatesDoesNotCountItTwice() {
    DividendDetail detail = new DividendDetail();
    detail.stampWithholding(
        "TREATY_W8BEN", new BigDecimal("0.10"), new BigDecimal("0.10"), TAX, TAX);
    when(dividends.findByTransactionTransactionId(TX)).thenReturn(Optional.of(detail));

    service.stampDividend(
        TX,
        "TREATY_W8BEN",
        new BigDecimal("0.100000"),
        new BigDecimal("0.10"),
        TAX,
        TAX,
        List.of(new RateStamp.AppliedRule(TAX, "TAX:DIV")),
        DAY);

    verify(dividends).save(detail);
    verify(events, never()).publishEvent(any(Object.class));
  }

  @Test
  void aNewlyStampedDividendCountsItsRules() {
    DividendDetail detail = new DividendDetail();
    when(dividends.findByTransactionTransactionId(TX)).thenReturn(Optional.of(detail));

    service.stampDividend(
        TX,
        "TREATY_W8BEN",
        new BigDecimal("0.10"),
        new BigDecimal("0.10"),
        TAX,
        FEES,
        List.of(
            new RateStamp.AppliedRule(TAX, "TAX:SRC"), new RateStamp.AppliedRule(FEES, "TAX:MX")),
        DAY);

    assertThat(detail.getWithholdingCondition()).isEqualTo("TREATY_W8BEN");
    verify(events, times(2)).publishEvent(any(RateAppliedEvent.class));
  }
}
