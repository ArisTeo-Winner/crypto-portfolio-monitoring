-- ADR-0040 F1: fecha en que una seguridad dejo de cotizar, segun la referencia de tickers del
-- proveedor (p. ej. Massive delisted_utc). Acompana a market_status = 'DELISTED' para que la
-- posicion pueda mostrar "dada de baja el ...". NULL = vigente o fecha desconocida.
ALTER TABLE asset_catalog ADD COLUMN IF NOT EXISTS delisted_on DATE;

COMMENT ON COLUMN asset_catalog.delisted_on
    IS 'ADR-0040 F1: fecha de baja en su plaza segun la referencia del proveedor. NULL = vigente o desconocida.';
