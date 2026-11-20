package com.mx.cryptomonitor.user.application.port.in;

import com.mx.cryptomonitor.shared.event.AuditEntry;

/** ADR-0039: escribe en la bitácora una entrada ya capturada (lo invoca el listener asíncrono). */
public interface RecordAuditEntryUseCase {

  void record(AuditEntry entry);
}
