package com.mx.cryptomonitor.asset.application.port.in;

import java.util.Optional;

/**
 * Referencia de EUA de un valor de la BMV (ADR-0032 D6). Un valor del SIC es la misma clase de
 * acción que su listado de EUA: comparten precio (convertido), splits, dividendos y fusiones.
 *
 * <ul>
 *   <li>Valor extranjero del SIC: su ticker de EUA ({@code MELIN} → {@code MELI}, {@code NVDA} →
 *       {@code NVDA}).
 *   <li>Emisora mexicana: vacío ({@code FMTY14}, {@code BIMBOA}, {@code WALMEX}), aunque tenga un
 *       ADR u OTC en EUA con otro ticker.
 * </ul>
 *
 * <p>Puede consultar a OpenFIGI: no usar en el hilo de una petición sensible a la latencia.
 */
public interface BmvIssueQueryPort {

  /**
   * @param bmvTicker clave de pizarra de la BMV, con o sin el asterisco de la serie única
   */
  Optional<String> referenceTicker(String bmvTicker);
}
