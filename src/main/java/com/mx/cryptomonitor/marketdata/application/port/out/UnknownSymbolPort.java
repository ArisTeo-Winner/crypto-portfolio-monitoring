package com.mx.cryptomonitor.marketdata.application.port.out;

/**
 * Símbolos que un proveedor declaró inexistentes (ADR-0035). Mientras un símbolo esté marcado no se
 * consulta a ningún proveedor. Es de mejor esfuerzo: una falla del almacén se comporta como "no
 * marcado" y nunca interrumpe la consulta.
 */
public interface UnknownSymbolPort {

  boolean isUnknown(String symbol);

  void markUnknown(String symbol, String providerName);
}
