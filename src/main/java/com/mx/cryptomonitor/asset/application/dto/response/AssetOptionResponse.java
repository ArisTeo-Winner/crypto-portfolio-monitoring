package com.mx.cryptomonitor.asset.application.dto.response;

/**
 * Un renglón del selector de activos.
 *
 * <p>Para acciones y ETFs, el listado lo identifican {@code symbol} + {@code mic} (ADR-0041):
 * BIMBOA en XMEX cotiza en MXN y BMBOY en PINX en USD, aunque sean la misma empresa. {@code
 * currency} es la moneda del listado; el frontend la usa como moneda por defecto de la operación y
 * manda {@code mic} al pedir el precio.
 *
 * @param exchange nombre corto de la bolsa para mostrar ({@code BMV}, {@code NASDAQ}); null si no
 *     aplica o no se conoce
 * @param mic código ISO 10383 de la bolsa ({@code XMEX}); null = se cotiza en EUA por ticker
 * @param country país de la bolsa, ISO 3166 alfa-2 ({@code MX}, {@code US}, {@code GB})
 * @param currency moneda en que cotiza el listado ({@code MXN}, {@code USD}, {@code GBX})
 */
public record AssetOptionResponse(
    String assetId,
    String symbol,
    String name,
    String assetType,
    String logoUrl,
    boolean supportedForTransactions,
    String exchange,
    String mic,
    String country,
    String currency) {}
