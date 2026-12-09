package com.mx.cryptomonitor.unit.transaction.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.transaction.application.service.TierMetricService;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

/** ADR-0047 D2: el escalón sale de las operaciones del propio usuario con ese broker. */
@ExtendWith(MockitoExtension.class)
class TierMetricServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final ZoneId MX = ZoneId.of("America/Mexico_City");

  @Mock private TransactionRepository transactions;
  @Mock private RateQueryPort rates;
  @Mock private TradingSessionQueryPort sessions;

  private TierMetricService service;

  @BeforeEach
  void setUp() {
    service = new TierMetricService(transactions, rates, sessions);
    lenient().when(rates.resolveBroker("GBM")).thenReturn(Optional.of("GBM"));
    lenient().when(rates.resolveBroker("Bursanet")).thenReturn(Optional.of("ACTINVER_TRADE"));
    lenient().when(rates.resolveBroker("IBKR")).thenReturn(Optional.of("IBKR"));
  }

  @Test
  void gbmAveragesTheLastThreeMonthsOfItsOwnOperationsInPesos() {
    when(transactions.findTierTrades(eq(USER), any(), any()))
        .thenReturn(
            List.of(
                row("GBM", "MXN", "1500000", "100"),
                row("GBM", "MXN", "1500000", "100"),
                row("Bursanet", "MXN", "9000000", "100"), // otro broker
                row("GBM", "USD", "50000", "10"))); // otra moneda

    Optional<BigDecimal> metric =
        service.metric(USER, "GBM", "AVG_TRADED_3M", "MXN", LocalDate.of(2026, 11, 29));

    assertThat(metric).hasValueSatisfying(m -> assertThat(m).isEqualByComparingTo("1000000.00"));
    ArgumentCaptor<OffsetDateTime> from = ArgumentCaptor.forClass(OffsetDateTime.class);
    ArgumentCaptor<OffsetDateTime> to = ArgumentCaptor.forClass(OffsetDateTime.class);
    verify(transactions).findTierTrades(eq(USER), from.capture(), to.capture());
    assertThat(from.getValue().atZoneSameInstant(MX).toLocalDate())
        .isEqualTo(LocalDate.of(2026, 8, 29));
    assertThat(to.getValue().atZoneSameInstant(MX).toLocalDate())
        .as("la operación del día no cuenta para su propio escalón")
        .isEqualTo(LocalDate.of(2026, 11, 29));
  }

  @Test
  void bursanetCountsThirtyBankingDaysSkippingHolidays() {
    // 2026-11-16 (Revolución, día inhábil de la BMV) no cuenta: la ventana se alarga un día.
    when(sessions.isClosedDay(anyString(), any()))
        .thenAnswer(inv -> LocalDate.of(2026, 11, 16).equals(inv.getArgument(1)));
    when(transactions.findTierTrades(eq(USER), any(), any()))
        .thenReturn(List.<Object[]>of(row("Bursanet", "MXN", "250000", "10")));

    Optional<BigDecimal> metric =
        service.metric(
            USER,
            "ACTINVER_TRADE",
            "SUM_TRADED_30_BUSINESS_DAYS",
            "MXN",
            LocalDate.of(2026, 11, 30));

    assertThat(metric).hasValueSatisfying(m -> assertThat(m).isEqualByComparingTo("250000"));
    ArgumentCaptor<OffsetDateTime> from = ArgumentCaptor.forClass(OffsetDateTime.class);
    verify(transactions).findTierTrades(eq(USER), from.capture(), any());
    // 30 días hábiles antes del 30 de noviembre, sin fines de semana ni el 16: 16 de octubre.
    assertThat(from.getValue().atZoneSameInstant(MX).toLocalDate())
        .isEqualTo(LocalDate.of(2026, 10, 16));
  }

  @Test
  void ibkrCountsTheSharesOfTheMonth() {
    when(transactions.findTierTrades(eq(USER), any(), any()))
        .thenReturn(List.of(row("IBKR", "USD", "5000", "300"), row("IBKR", "USD", "800", "110")));

    Optional<BigDecimal> metric =
        service.metric(USER, "IBKR", "SHARES_MONTH", "SHARES", LocalDate.of(2026, 11, 29));

    assertThat(metric).hasValueSatisfying(m -> assertThat(m).isEqualByComparingTo("410"));
  }

  @Test
  void aScheduleWithoutTiersHasNoMetric() {
    assertThat(service.metric(USER, "IBKR", "NONE", null, LocalDate.of(2026, 11, 29))).isEmpty();
  }

  private static Object[] row(String broker, String currency, String amount, String quantity) {
    return new Object[] {broker, currency, new BigDecimal(amount), new BigDecimal(quantity)};
  }
}
