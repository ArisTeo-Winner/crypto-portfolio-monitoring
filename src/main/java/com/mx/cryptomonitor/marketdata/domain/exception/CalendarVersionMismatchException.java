package com.mx.cryptomonitor.marketdata.domain.exception;

/**
 * El recurso cambió desde que el administrador lo leyó (ADR-0043 D3): {@code If-Match} no coincide
 * con la versión actual, 412. Evita que dos administradores se pisen.
 */
public class CalendarVersionMismatchException extends RuntimeException {

  private final long currentVersion;

  public CalendarVersionMismatchException(long currentVersion) {
    super("La publicación cambió; vuelve a leerla antes de modificarla");
    this.currentVersion = currentVersion;
  }

  public long getCurrentVersion() {
    return currentVersion;
  }
}
