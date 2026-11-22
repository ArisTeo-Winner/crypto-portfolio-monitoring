package com.mx.cryptomonitor.asset.application.port.out;

/**
 * Referencia de listados de EUA (ADR-0040 F2): respaldo de OpenFIGI para el FIGI y fuente de la
 * bolsa primaria, que OpenFIGI no da (un valor de NASDAQ también aparece negociado en NYSE).
 */
public interface UsListingReferencePort {

  ReferenceOutcome lookup(String ticker);

  enum ReferenceStatus {
    FOUND,
    /** Sin listado vigente con ese ticker (no existe o fue dado de baja). */
    NOT_FOUND,
    ERROR
  }

  /**
   * @param primaryMic bolsa primaria (p. ej. {@code XNAS}); puede faltar
   */
  record ReferenceOutcome(
      ReferenceStatus status,
      String compositeFigi,
      String shareClassFigi,
      String primaryMic,
      String name) {

    public static ReferenceOutcome notFound() {
      return new ReferenceOutcome(ReferenceStatus.NOT_FOUND, null, null, null, null);
    }

    public static ReferenceOutcome error() {
      return new ReferenceOutcome(ReferenceStatus.ERROR, null, null, null, null);
    }
  }
}
