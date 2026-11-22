package com.mx.cryptomonitor.transaction.domain.friction;

/**
 * Puerto de cálculo de la fricción de corretaje (ADR-0040 F5). Cada broker implementa el suyo; hoy
 * solo existe GBM ({@link GbmFrictionCalculator}), que cubre sus tickets de BMV/SIC, sus
 * operaciones en dólares vía DriveWealth y el alta manual. Las tasas son configuración: el código
 * no fija cargos de mercado que nadie haya confirmado.
 */
public interface FrictionCalculator {

  boolean supports(TicketKind kind);

  FrictionBreakdown calculate(BrokerTicket ticket);
}
