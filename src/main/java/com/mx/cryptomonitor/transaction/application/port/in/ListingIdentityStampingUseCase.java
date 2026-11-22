package com.mx.cryptomonitor.transaction.application.port.in;

import com.mx.cryptomonitor.shared.event.ListingIdentityResolvedEvent;

/** Sellado de la identidad del listado en operaciones y posiciones (ADR-0040 F2). */
public interface ListingIdentityStampingUseCase {

  /**
   * @return cuántas operaciones se sellaron
   */
  int stamp(ListingIdentityResolvedEvent event);

  /**
   * @return cuántos listados sin FIGI se pidieron de nuevo
   */
  int requestMissing();
}
