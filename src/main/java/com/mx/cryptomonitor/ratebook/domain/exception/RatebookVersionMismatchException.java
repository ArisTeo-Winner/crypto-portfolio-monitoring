package com.mx.cryptomonitor.ratebook.domain.exception;

/** {@code If-Match} con una versión que ya no es la vigente (412, con el ETag actual). */
public class RatebookVersionMismatchException extends RuntimeException {

  private final long currentVersion;

  public RatebookVersionMismatchException(long currentVersion) {
    super(
        "La publicación cambió desde que se leyó; vuelve a leerla (versión actual "
            + currentVersion
            + ")");
    this.currentVersion = currentVersion;
  }

  public long getCurrentVersion() {
    return currentVersion;
  }
}
