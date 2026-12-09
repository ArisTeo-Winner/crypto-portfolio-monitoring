package com.mx.cryptomonitor.unit.ratebook.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.application.port.out.RatebookSharedCachePort;
import com.mx.cryptomonitor.ratebook.application.service.RateQueryService;
import com.mx.cryptomonitor.ratebook.domain.repository.BrokerAliasRepository;
import com.mx.cryptomonitor.ratebook.domain.repository.RatebookPublicationRepository;

/**
 * ADR-0047 D7: la caché local del puntero vigente tiene tope, aunque el broker venga del usuario.
 */
class RateQueryServiceTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 2);

  private final RatebookPublicationRepository publications =
      mock(RatebookPublicationRepository.class);
  private final BrokerAliasRepository aliases = mock(BrokerAliasRepository.class);
  private final RatebookSharedCachePort shared = mock(RatebookSharedCachePort.class);
  private RateQueryService service;

  @BeforeEach
  void setUp() {
    service =
        new RateQueryService(
            publications,
            aliases,
            shared,
            Clock.fixed(Instant.parse("2026-12-02T18:00:00Z"), ZoneOffset.UTC),
            Duration.ofSeconds(60));
    when(aliases.findById(anyString())).thenReturn(Optional.empty());
    // Sin versión publicada para ningún broker: el puntero dice "no hay".
    when(shared.currentPointer(any(), anyString())).thenReturn(Optional.of(Optional.empty()));
  }

  @Test
  void aCachedPointerIsNotReadAgainWhileItIsFresh() {
    service.feeSchedule("GBM", "STANDARD", "MX_BMV", "STOCK", "BUY", "ANY", DAY);
    service.feeSchedule("GBM", "STANDARD", "MX_BMV", "STOCK", "BUY", "ANY", DAY);

    verify(shared, times(1)).currentPointer(RatebookKind.BROKER_FEES, "GBM");
  }

  @Test
  void manyDistinctBrokersEvictTheOldestPointersInsteadOfGrowingWithoutBound() {
    service.feeSchedule("GBM", "STANDARD", "MX_BMV", "STOCK", "BUY", "ANY", DAY);
    for (int i = 0; i < 300; i++) {
      assertThat(
              service.feeSchedule("BROKER_" + i, "STANDARD", "MX_BMV", "STOCK", "BUY", "ANY", DAY))
          .isEmpty();
    }

    service.feeSchedule("GBM", "STANDARD", "MX_BMV", "STOCK", "BUY", "ANY", DAY);

    // El puntero de GBM salió de la memoria local (tope de 256) y se vuelve a pedir.
    verify(shared, times(2)).currentPointer(eq(RatebookKind.BROKER_FEES), eq("GBM"));
  }
}
