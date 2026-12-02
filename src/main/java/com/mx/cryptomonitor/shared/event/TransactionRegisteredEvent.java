package com.mx.cryptomonitor.shared.event;

import java.time.LocalDate;

/**
 * Evento de integración (ADR-0024) que {@code transaction} publica cuando se registra una compra de
 * un activo elegible para dividendos (STOCK/ETF). Lo consume {@code marketdata} para disparar el
 * poblado del historial de dividendos de ese símbolo de forma automática (sin pasar por el endpoint
 * admin), y {@code portfolio} para precargar sus cierres diarios (ADR-0034 D11).
 *
 * <p>Vive en el módulo {@code shared} (OPEN) a propósito: {@code transaction} ya depende de {@code
 * marketdata} (escucha sus eventos de dividendo/merger), así que si {@code marketdata} dependiera a
 * su vez de un tipo de {@code transaction} se formaría un ciclo de módulos que Spring Modulith
 * prohíbe. Al declararlo en {@code shared}, ambos módulos dependen solo de {@code shared} y no
 * entre sí.
 *
 * <p>{@code assetType} viaja como {@code String} (nombre del enum, p. ej. {@code "STOCK"}) para no
 * acoplar el enum de dominio de {@code transaction}.
 *
 * @param mic bolsa del listado (XMEX en México); null si no se puede afirmar, como en EUA, que
 *     tiene varias
 * @param currency moneda de la operación: con la bolsa decide de qué mercado son los cierres
 * @param operationDate fecha de la operación: la precarga cubre desde ahí
 */
public record TransactionRegisteredEvent(
    String assetSymbol, String assetType, String mic, String currency, LocalDate operationDate) {

  /** Sin datos del listado: solo sirve para dividendos; la precarga de cierres lo ignora. */
  public TransactionRegisteredEvent(String assetSymbol, String assetType) {
    this(assetSymbol, assetType, null, null, null);
  }
}
