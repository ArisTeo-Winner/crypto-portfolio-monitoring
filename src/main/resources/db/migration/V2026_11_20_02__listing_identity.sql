-- ADR-0040 F2: identidad del listado en operaciones y posiciones.
--   share_class_figi  -> el instrumento (une MELI de NASDAQ con MELIN del SIC)
--   composite_figi    -> el listado en un mercado (EUA, México, Londres)
--   mic               -> bolsa del listado primario (XNAS, XNYS, XMEX, XLON)
--   quote_currency    -> moneda en que cotiza el listado (USD, MXN, GBX)
-- Nullable: se llenan al resolver el listado, de forma asíncrona.

ALTER TABLE transaction ADD COLUMN IF NOT EXISTS share_class_figi VARCHAR(12);
ALTER TABLE transaction ADD COLUMN IF NOT EXISTS composite_figi VARCHAR(12);
ALTER TABLE transaction ADD COLUMN IF NOT EXISTS mic VARCHAR(4);
ALTER TABLE transaction ADD COLUMN IF NOT EXISTS quote_currency VARCHAR(3);

CREATE INDEX IF NOT EXISTS idx_transaction_listing_pending
    ON transaction (asset_symbol)
    WHERE composite_figi IS NULL;

ALTER TABLE portfolio_entry ADD COLUMN IF NOT EXISTS share_class_figi VARCHAR(12);
ALTER TABLE portfolio_entry ADD COLUMN IF NOT EXISTS composite_figi VARCHAR(12);
ALTER TABLE portfolio_entry ADD COLUMN IF NOT EXISTS mic VARCHAR(4);
ALTER TABLE portfolio_entry ADD COLUMN IF NOT EXISTS quote_currency VARCHAR(3);

-- Un registro por listado. Antes de resolver, el listado se busca por (ticker, mercado compuesto):
-- es lo que una operación permite saber siempre. Así SYNT de Londres y SYNT de NASDAQ son filas
-- distintas sin cambiar la llave de asset_catalog.
CREATE TABLE IF NOT EXISTS security_listing (
    listing_id       UUID PRIMARY KEY,
    ticker           VARCHAR(20)  NOT NULL,
    composite_code   VARCHAR(4)   NOT NULL,
    mic              VARCHAR(4),
    quote_currency   VARCHAR(3),
    composite_figi   VARCHAR(12),
    share_class_figi VARCHAR(12),
    local_ticker     VARCHAR(30),
    name             VARCHAR(255),
    figi_status      VARCHAR(16)  NOT NULL,
    source           VARCHAR(20),
    attempts         INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ,
    resolved_at      TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_security_listing_ticker_market UNIQUE (ticker, composite_code),
    CONSTRAINT ck_security_listing_figi_status
        CHECK (figi_status IN ('PENDING', 'RESOLVED', 'UNRESOLVED'))
);

CREATE INDEX IF NOT EXISTS idx_security_listing_composite_figi
    ON security_listing (composite_figi);
CREATE INDEX IF NOT EXISTS idx_security_listing_share_class_figi
    ON security_listing (share_class_figi);
CREATE INDEX IF NOT EXISTS idx_security_listing_due
    ON security_listing (next_attempt_at)
    WHERE figi_status <> 'RESOLVED';
