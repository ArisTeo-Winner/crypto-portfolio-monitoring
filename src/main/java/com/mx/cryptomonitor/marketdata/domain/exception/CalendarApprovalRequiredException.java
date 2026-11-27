package com.mx.cryptomonitor.marketdata.domain.exception;

/** Cuatro ojos activo: quien creó el borrador no puede publicarlo (ADR-0043 D5), 403. */
public class CalendarApprovalRequiredException extends RuntimeException {

  public CalendarApprovalRequiredException() {
    super("La publicación requiere un segundo administrador distinto de quien creó el borrador");
  }
}
