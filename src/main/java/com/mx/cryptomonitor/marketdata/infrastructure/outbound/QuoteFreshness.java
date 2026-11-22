package com.mx.cryptomonitor.marketdata.infrastructure.outbound;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Antigüedad máxima aceptable de una cotización para tratarla como precio actual (ADR-0040 F0).
 *
 * <p>Ante un ticker dado de baja, algunos proveedores responden con la última barra que existió
 * (Massive devolvió para SYNT el cierre de Syntel del 2018-10-09). Sin este filtro ese valor se
 * guardaba como último precio conocido y la posición se valuaba con él. Una cotización sin fecha se
 * acepta: el filtro solo descarta lo que el proveedor fecha explícitamente como viejo.
 */
public final class QuoteFreshness {

  private static final QuoteFreshness DISABLED = new QuoteFreshness(null, Duration.ZERO);

  private final Clock clock;
  private final Duration maxAge;

  private QuoteFreshness(Clock clock, Duration maxAge) {
    this.clock = clock;
    this.maxAge = maxAge;
  }

  /** {@code maxAge} nulo, cero o negativo desactiva el filtro. */
  public static QuoteFreshness of(Clock clock, Duration maxAge) {
    if (clock == null || maxAge == null || maxAge.isZero() || maxAge.isNegative()) {
      return DISABLED;
    }
    return new QuoteFreshness(clock, maxAge);
  }

  public static QuoteFreshness disabled() {
    return DISABLED;
  }

  public boolean isEnabled() {
    return clock != null;
  }

  public Duration maxAge() {
    return maxAge;
  }

  public boolean isStale(Instant asOf) {
    return isEnabled() && asOf != null && asOf.isBefore(clock.instant().minus(maxAge));
  }

  /**
   * Un día de operación cuenta como vigente hasta que termina (medianoche UTC del día siguiente).
   */
  public boolean isStale(LocalDate tradingDay) {
    return tradingDay != null
        && isStale(tradingDay.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
  }
}
