package com.mx.cryptomonitor.tax.domain.model;

/**
 * Dónde está custodiado el valor (ADR-0040 F5). Junto con la bolsa decide la jurisdicción fiscal:
 * un intermediario mexicano retiene y emite constancia; un custodio extranjero no.
 */
public enum Custody {
  /** Intermediario mexicano (GBM en la BMV/SIC): retiene y emite constancia. */
  DOMESTIC_INTERMEDIARY,
  /** Custodio en el extranjero (DriveWealth para las operaciones en dólares de GBM). */
  FOREIGN_CUSTODIAN,
  UNKNOWN
}
