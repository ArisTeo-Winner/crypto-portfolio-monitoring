package com.mx.cryptomonitor.shared.event;

/**
 * Pide identificar el listado de un valor operado (ADR-0040 F2). Lo publica {@code transaction} al
 * registrar una operación de acción o ETF sin FIGI, y su respaldo diario para las filas viejas; lo
 * atiende {@code asset}, que resuelve el FIGI fuera del hilo de la petición.
 *
 * <p>Viaja la bolsa y la moneda tal como las trae la operación: con ellas {@code asset} deduce el
 * mercado compuesto y el MIC ({@link com.mx.cryptomonitor.shared.identity.ListingMarkets}).
 */
public record ListingIdentityRequestedEvent(
    String symbol, String assetType, String exchange, String currency) {}
