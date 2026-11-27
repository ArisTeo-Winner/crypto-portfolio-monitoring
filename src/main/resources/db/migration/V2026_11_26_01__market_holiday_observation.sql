-- ADR-0042 F1: calendario de mercado multi-fuente.
-- market_holiday_observation guarda lo que dijo cada fuente sobre cada día (evidencia con
-- procedencia); market_holiday pasa a ser el modelo de lectura conciliado.

CREATE TABLE IF NOT EXISTS market_holiday_observation (
    market        VARCHAR(16) NOT NULL,
    holiday_date  DATE        NOT NULL,
    source        VARCHAR(24) NOT NULL,
    verdict       VARCHAR(12) NOT NULL,
    early_close   TIME        NULL,
    name          VARCHAR(80) NULL,
    observed_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (market, holiday_date, source),
    CONSTRAINT ck_mho_source CHECK (source IN ('MANUAL', 'BMV_OFFICIAL', 'SEED', 'BMV_RULES',
        'BANXICO_FIX', 'FMP', 'API_NINJAS', 'FINNHUB', 'MASSIVE')),
    CONSTRAINT ck_mho_verdict CHECK (verdict IN ('CLOSED', 'EARLY_CLOSE', 'OPEN')),
    CONSTRAINT ck_mho_early_close CHECK ((verdict = 'EARLY_CLOSE') = (early_close IS NOT NULL))
);

CREATE INDEX IF NOT EXISTS idx_mho_market_date ON market_holiday_observation (market, holiday_date);

ALTER TABLE market_holiday
    ADD COLUMN IF NOT EXISTS status      VARCHAR(12)  NOT NULL DEFAULT 'CONFIRMED',
    ADD COLUMN IF NOT EXISTS sources     VARCHAR(120) NOT NULL DEFAULT 'SEED',
    ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMPTZ  NULL;

ALTER TABLE market_holiday
    ADD CONSTRAINT ck_market_holiday_status CHECK (status IN ('CONFIRMED', 'PROVISIONAL', 'OVERRIDE'));

-- Lo que ya estaba (seed de Flyway, generación por reglas y sincronización de EUA) se conserva
-- como evidencia SEED, para que la conciliación no lo pierda.
INSERT INTO market_holiday_observation (market, holiday_date, source, verdict, early_close, name, observed_at)
SELECT market,
       holiday_date,
       'SEED',
       CASE WHEN early_close IS NULL THEN 'CLOSED' ELSE 'EARLY_CLOSE' END,
       early_close,
       name,
       now()
FROM market_holiday
ON CONFLICT (market, holiday_date, source) DO NOTHING;
