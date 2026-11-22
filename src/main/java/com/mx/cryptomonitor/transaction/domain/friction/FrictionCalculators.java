package com.mx.cryptomonitor.transaction.domain.friction;

import java.util.List;

/**
 * Elige la calculadora de fricción del comprobante (ADR-0040 F5): la primera que lo soporta. Un
 * broker nuevo se agrega como otra implementación de {@link FrictionCalculator}, sin tocar a los
 * llamadores.
 */
public final class FrictionCalculators implements FrictionCalculator {

  private final List<FrictionCalculator> calculators;

  public FrictionCalculators(List<FrictionCalculator> calculators) {
    this.calculators = List.copyOf(calculators);
  }

  @Override
  public boolean supports(TicketKind kind) {
    return calculators.stream().anyMatch(c -> c.supports(kind));
  }

  @Override
  public FrictionBreakdown calculate(BrokerTicket ticket) {
    return calculators.stream()
        .filter(c -> c.supports(ticket.kind()))
        .findFirst()
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "No hay calculadora de friccion para el comprobante " + ticket.kind()))
        .calculate(ticket);
  }
}
