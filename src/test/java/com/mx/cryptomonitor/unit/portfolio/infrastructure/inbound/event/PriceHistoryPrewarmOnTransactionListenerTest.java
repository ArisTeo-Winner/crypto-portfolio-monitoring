package com.mx.cryptomonitor.unit.portfolio.infrastructure.inbound.event;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.portfolio.application.port.in.PrewarmPriceHistoryUseCase;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.event.PriceHistoryPrewarmOnTransactionListener;
import com.mx.cryptomonitor.shared.event.TransactionRegisteredEvent;

@ExtendWith(MockitoExtension.class)
class PriceHistoryPrewarmOnTransactionListenerTest {

  private static final LocalDate OPERATION = LocalDate.of(2026, 11, 20);

  @Mock private PrewarmPriceHistoryUseCase prewarm;

  @InjectMocks private PriceHistoryPrewarmOnTransactionListener listener;

  @Test
  void prewarmsTheListingOfThePurchaseFromItsOperationDate() {
    listener.onTransactionRegistered(
        new TransactionRegisteredEvent("BIMBOA", "STOCK", "XMEX", "MXN", OPERATION));

    verify(prewarm).prewarm("BIMBOA", "STOCK", "XMEX", "MXN", OPERATION);
  }

  @Test
  void aFailedPrewarmDoesNotPropagate() {
    doThrow(new IllegalStateException("proveedor caido"))
        .when(prewarm)
        .prewarm(anyString(), anyString(), any(), any(), any());

    assertThatCode(
            () ->
                listener.onTransactionRegistered(
                    new TransactionRegisteredEvent("WETO", "STOCK", null, "USD", OPERATION)))
        .doesNotThrowAnyException();
  }
}
