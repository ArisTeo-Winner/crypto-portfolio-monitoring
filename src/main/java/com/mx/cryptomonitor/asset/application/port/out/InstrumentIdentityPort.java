package com.mx.cryptomonitor.asset.application.port.out;

import java.util.List;
import java.util.Optional;

/**
 * Puerto hacia el proveedor de identidad canonica de instrumentos (OpenFIGI, ADR-0019). Solo
 * identidad: FIGI (composite/share-class) + metadata estatica. No trae precios, dividendos ni
 * corporate actions. El FIGI es inmutable, por eso se resuelve una vez y no se re-consulta.
 */
public interface InstrumentIdentityPort {

  Optional<InstrumentIdentity> resolveByTicker(String ticker, String exchCode);

  /**
   * Resuelve varias consultas en lote (ADR-0040 F2). Devuelve un resultado por consulta, en el
   * mismo orden. Un error del proveedor no se confunde con "no existe": el primero se reintenta
   * pronto, el segundo con espera larga.
   */
  List<MappingOutcome> map(List<MappingQuery> queries);

  record InstrumentIdentity(
      String compositeFigi,
      String shareClassFigi,
      String securityType,
      String marketSector,
      String name,
      String ticker,
      String exchCode) {

    public InstrumentIdentity(
        String compositeFigi,
        String shareClassFigi,
        String securityType,
        String marketSector,
        String name) {
      this(compositeFigi, shareClassFigi, securityType, marketSector, name, null, null);
    }
  }

  enum IdType {
    TICKER,
    /** Clase de acción: encuentra el listado local aunque su ticker sea otro (MELI → MELIN). */
    SHARE_CLASS_FIGI
  }

  /**
   * @param exchCode código de mercado de OpenFIGI ({@code US}, {@code MM}, {@code LN})
   */
  record MappingQuery(IdType idType, String value, String exchCode) {}

  enum MappingStatus {
    FOUND,
    NOT_FOUND,
    ERROR
  }

  record MappingOutcome(MappingStatus status, InstrumentIdentity identity) {

    public static MappingOutcome found(InstrumentIdentity identity) {
      return new MappingOutcome(MappingStatus.FOUND, identity);
    }

    public static MappingOutcome notFound() {
      return new MappingOutcome(MappingStatus.NOT_FOUND, null);
    }

    public static MappingOutcome error() {
      return new MappingOutcome(MappingStatus.ERROR, null);
    }
  }
}
