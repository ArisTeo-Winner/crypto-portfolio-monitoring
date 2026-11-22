package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.CostingMethod;
import com.mx.cryptomonitor.portfolio.application.port.in.RealizedGainsQueryPort.RealizedGain;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.RealizedGainsQueryService;

/** La moneda es parte de la posición (ADR-0032 D2): los lotes no se cruzan entre monedas. */
class RealizedGainsQueryServiceTest {

  private static final UUID USER = UUID.randomUUID();

  private final TransactionHistoryPort history = mock(TransactionHistoryPort.class);
  private final RealizedGainsQueryService service = new RealizedGainsQueryService(history);

  @ParameterizedTest
  @EnumSource(CostingMethod.class)
  void aSaleInDollarsOnlyConsumesLotsBoughtInDollars(CostingMethod method) {
    when(history.getTransactionsByUser(USER))
        .thenReturn(
            List.of(
                // NVDA en el SIC, en pesos: 2 títulos a 3,307 MXN
                trade("BUY", "2", "3307", "MXN", 1),
                // NVDA en NASDAQ, en dólares: 1 título a 100 USD
                trade("BUY", "1", "100", "USD", 2),
                trade("SELL", "1", "180", "USD", 3)));

    List<RealizedGain> gains = service.realizedGains(USER, method);

    assertThat(gains).hasSize(1);
    assertThat(gains.get(0).currency()).isEqualTo("USD");
    // 180 − 100; antes, con lotes mezclados, se restaba el costo en pesos: 180 − 3,307
    assertThat(gains.get(0).realizedAmount()).isEqualByComparingTo("80");
  }

  private static PortfolioTransactionSnapshot trade(
      String type, String quantity, String price, String currency, int day) {
    BigDecimal qty = new BigDecimal(quantity);
    BigDecimal unit = new BigDecimal(price);
    return new PortfolioTransactionSnapshot(
        "NVDA",
        "STOCK",
        type,
        null,
        qty,
        qty.multiply(unit),
        unit,
        BigDecimal.ZERO,
        null,
        OffsetDateTime.of(2026, 1, day, 15, 0, 0, 0, ZoneOffset.UTC),
        currency);
  }
}
