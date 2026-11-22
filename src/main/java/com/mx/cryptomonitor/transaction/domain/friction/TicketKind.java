package com.mx.cryptomonitor.transaction.domain.friction;

/** Tipo de comprobante de corretaje del que sale la fricción (ADR-0040 F5). */
public enum TicketKind {
  /** Ticket de GBM en la BMV/SIC: comisión por tasa + IVA sobre la comisión. */
  GBM_MX_EQUITY,
  /** Confirmación de DriveWealth (operaciones en dólares de GBM): montos absolutos, sin IVA. */
  DRIVEWEALTH,
  /** Desglose capturado por el usuario: montos absolutos leídos del comprobante. */
  MANUAL
}
