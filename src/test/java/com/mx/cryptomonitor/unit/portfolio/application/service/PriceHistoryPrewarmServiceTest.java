package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.mx.cryptomonitor.portfolio.application.service.DailyPriceHistoryStore;
import com.mx.cryptomonitor.portfolio.application.service.PriceHistoryPrewarmService;
import com.mx.cryptomonitor.portfolio.application.service.PriceListing;

/** ADR-0034 D11: de qué mercado se precargan los cierres de una compra. */
class PriceHistoryPrewarmServiceTest {

  private static final LocalDate OPERATION = LocalDate.of(2026, 11, 20);

  private final DailyPriceHistoryStore store = mock(DailyPriceHistoryStore.class);

  @SuppressWarnings("unchecked")
  private final ObjectProvider<DailyPriceHistoryStore> provider = mock(ObjectProvider.class);

  private PriceHistoryPrewarmService service;

  @BeforeEach
  void setUp() {
    when(provider.getIfAvailable()).thenReturn(store);
    service = new PriceHistoryPrewarmService(provider);
  }

  @Test
  void aBmvPurchaseIsPrewarmedInPesos() {
    service.prewarm("bimboa", "STOCK", "XMEX", "MXN", OPERATION);

    verify(store).prewarm(new PriceListing("MX", "BIMBOA", "MXN", "XMEX"), OPERATION);
  }

  @Test
  void aUsPurchaseWithoutMicIsPrewarmedInDollars() {
    service.prewarm("WETO", "ETF", null, "USD", OPERATION);

    verify(store).prewarm(new PriceListing("US", "WETO", "USD", null), OPERATION);
  }

  @Test
  void assetsOutsideTheStoreAreIgnored() {
    service.prewarm("BTC", "CRYPTO", null, "USD", OPERATION);
    service.prewarm("VOD", "STOCK", "XLON", "GBP", OPERATION);
    service.prewarm("WETO", "STOCK", null, "USD", null);

    verify(store, never()).prewarm(any(), any());
  }

  @Test
  void withTheStoreOffNothingHappens() {
    when(provider.getIfAvailable()).thenReturn(null);

    service.prewarm("WETO", "STOCK", null, "USD", OPERATION);

    verify(store, never()).prewarm(any(), any());
  }
}
