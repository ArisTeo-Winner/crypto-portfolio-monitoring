-- ADR-0047 F1: tarifario oficial (módulo ratebook), en su propio esquema (D0, Regla 2).
-- Ninguna tabla de este esquema tiene llaves foráneas fuera de él: created_by/published_by son ids
-- del módulo user, guardados como UUID sin restricción.
CREATE SCHEMA IF NOT EXISTS ratebook;

CREATE TABLE ratebook.publication (
    id                 UUID         PRIMARY KEY,
    kind               VARCHAR(16)  NOT NULL,
    scope_key          VARCHAR(64)  NOT NULL,
    version            INTEGER      NOT NULL,
    status             VARCHAR(16)  NOT NULL,
    source_reference   VARCHAR(300) NOT NULL,
    source_url         VARCHAR(512) NOT NULL,
    source_captured_at DATE         NOT NULL,
    evidence_sha256    VARCHAR(64),
    retroactive_reason VARCHAR(500),
    notes              VARCHAR(500),
    created_by         UUID         NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    published_by       UUID,
    published_at       TIMESTAMPTZ,
    closed_by          UUID,
    closed_at          TIMESTAMPTZ,
    close_reason       VARCHAR(500),
    supersedes_id      UUID REFERENCES ratebook.publication (id),
    idempotency_key    VARCHAR(80),
    row_version        BIGINT       NOT NULL,
    CONSTRAINT uq_ratebook_publication_version UNIQUE (kind, scope_key, version),
    CONSTRAINT uq_ratebook_publication_idempotency UNIQUE (created_by, idempotency_key),
    CONSTRAINT ck_ratebook_publication_kind CHECK (kind IN ('TAX_RULES', 'BROKER_FEES')),
    CONSTRAINT ck_ratebook_publication_status
        CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'DISCARDED'))
);

-- Una sola versión vigente por ámbito.
CREATE UNIQUE INDEX ux_ratebook_one_published
    ON ratebook.publication (kind, scope_key) WHERE status = 'PUBLISHED';

CREATE TABLE ratebook.tax_rule (
    publication_id  UUID         NOT NULL REFERENCES ratebook.publication (id),
    line_no         INTEGER      NOT NULL,
    concept         VARCHAR(40)  NOT NULL,
    region          VARCHAR(24)  NOT NULL,
    counterparty    VARCHAR(8)   NOT NULL,
    condition       VARCHAR(24)  NOT NULL,
    rate            NUMERIC(9, 6) NOT NULL,
    basis           VARCHAR(24)  NOT NULL,
    period          VARCHAR(16)  NOT NULL,
    valid_from      DATE         NOT NULL,
    valid_to        DATE,
    legal_reference VARCHAR(200) NOT NULL,
    PRIMARY KEY (publication_id, line_no),
    CONSTRAINT ck_ratebook_tax_rate CHECK (rate >= 0 AND rate <= 0.5),
    CONSTRAINT ck_ratebook_tax_validity CHECK (valid_to IS NULL OR valid_to > valid_from)
);
CREATE INDEX ix_ratebook_tax_rule_lookup ON ratebook.tax_rule (publication_id, concept, valid_from);

CREATE TABLE ratebook.fee_rule (
    publication_id       UUID          NOT NULL REFERENCES ratebook.publication (id),
    line_no              INTEGER       NOT NULL,
    plan_code            VARCHAR(32)   NOT NULL,
    market               VARCHAR(16)   NOT NULL,
    instrument           VARCHAR(16)   NOT NULL,
    component            VARCHAR(32)   NOT NULL,
    side                 VARCHAR(8)    NOT NULL,
    liquidity_role       VARCHAR(8)    NOT NULL,
    tier_basis           VARCHAR(32)   NOT NULL,
    tier_unit            VARCHAR(8),
    tier_lower           NUMERIC(19, 2),
    tier_lower_inclusive BOOLEAN       NOT NULL,
    tier_upper           NUMERIC(19, 2),
    tier_upper_inclusive BOOLEAN       NOT NULL,
    rate                 NUMERIC(12, 8),
    amount               NUMERIC(19, 4),
    min_per_order        NUMERIC(19, 4),
    max_pct_of_trade     NUMERIC(9, 6),
    currency             VARCHAR(3)    NOT NULL,
    rounding             VARCHAR(16)   NOT NULL,
    vat_applies          BOOLEAN       NOT NULL,
    vat_base             VARCHAR(16),
    valid_from           DATE          NOT NULL,
    valid_to             DATE,
    PRIMARY KEY (publication_id, line_no),
    CONSTRAINT ck_ratebook_fee_validity CHECK (valid_to IS NULL OR valid_to > valid_from),
    CONSTRAINT ck_ratebook_fee_non_negative CHECK (
        (rate IS NULL OR rate >= 0) AND (amount IS NULL OR amount >= 0)
        AND (min_per_order IS NULL OR min_per_order >= 0)
        AND (max_pct_of_trade IS NULL OR max_pct_of_trade >= 0))
);
CREATE INDEX ix_ratebook_fee_rule_lookup
    ON ratebook.fee_rule (publication_id, plan_code, market, component, valid_from);

CREATE TABLE ratebook.plan (
    publication_id UUID        NOT NULL REFERENCES ratebook.publication (id),
    line_no        INTEGER     NOT NULL,
    plan_code      VARCHAR(32) NOT NULL,
    display_name   VARCHAR(80) NOT NULL,
    eligibility    VARCHAR(32) NOT NULL,
    PRIMARY KEY (publication_id, line_no),
    CONSTRAINT ck_ratebook_plan_eligibility
        CHECK (eligibility IN ('ANY', 'US_RESIDENTS_ONLY', 'MX_RESIDENTS_ONLY'))
);

CREATE TABLE ratebook.broker_alias (
    alias       VARCHAR(64) PRIMARY KEY,
    broker_code VARCHAR(32) NOT NULL
);

-- Proyección del uso de cada regla (D7), alimentada por RateAppliedEvent. Solo sirve al impacto de
-- la vista previa; si se pierde, ningún cálculo cambia.
CREATE TABLE ratebook.rate_usage (
    publication_id UUID         NOT NULL REFERENCES ratebook.publication (id),
    rule_key       VARCHAR(160) NOT NULL,
    applied_on     DATE         NOT NULL,
    usage_count    BIGINT       NOT NULL,
    PRIMARY KEY (publication_id, rule_key, applied_on)
);

CREATE TABLE ratebook.rate_usage_event (
    event_id    UUID        PRIMARY KEY,
    received_at TIMESTAMPTZ NOT NULL
);

INSERT INTO ratebook.broker_alias (alias, broker_code) VALUES
    ('BURSANET', 'ACTINVER_TRADE'),
    ('ACTINVER', 'ACTINVER_TRADE'),
    ('INTERACTIVE BROKERS', 'IBKR');

-- Auditoría del tarifario (ADR-0047 D5): se agregan sus tipos al CHECK de audit_logs.
ALTER TABLE audit_logs DROP CONSTRAINT IF EXISTS audit_logs_event_type_check;

ALTER TABLE audit_logs ADD CONSTRAINT audit_logs_event_type_check
CHECK (event_type IN (
  'USER_REGISTER_SUCCESS',
  'USER_REGISTER_CONFLICT',
  'AUTH_LOGIN_SUCCESS',
  'AUTH_LOGIN_FAILED',
  'AUTH_LOGOUT_SUCCESS',
  'AUTH_LOGOUT_FAILED',
  'TOKEN_REFRESH_SUCCESS',
  'TOKEN_REFRESH_FAILED',
  'REFRESH_TOKEN_REVOKED',
  'REFRESH_TOKEN_REVOKE_FAILED',
  'TRANSACTION_CREATE_SUCCESS',
  'TRANSACTION_CREATE_FAILED',
  'TRANSACTION_UPDATE_SUCCESS',
  'TRANSACTION_UPDATE_FAILED',
  'TRANSACTION_DELETE_SUCCESS',
  'TRANSACTION_DELETE_FAILED',
  'MARKET_CALENDAR_DRAFT_CREATED',
  'MARKET_CALENDAR_DRAFT_UPDATED',
  'MARKET_CALENDAR_DRAFT_DISCARDED',
  'MARKET_CALENDAR_PUBLISHED',
  'MARKET_CALENDAR_WITHDRAWN',
  'MARKET_CALENDAR_OVERRIDE_CREATED',
  'MARKET_CALENDAR_OVERRIDE_REVOKED',
  'MARKET_CALENDAR_ACTION_FAILED',
  'RATEBOOK_DRAFT_CREATED',
  'RATEBOOK_DRAFT_UPDATED',
  'RATEBOOK_DRAFT_DISCARDED',
  'RATEBOOK_PUBLISHED',
  'RATEBOOK_WITHDRAWN',
  'RATEBOOK_ACTION_FAILED'
));

-- ─── Carga inicial (D8.1) como BORRADORES, no como versiones publicadas ──────────────────────
-- Cada borrador lo revisa un administrador contra su fuente y lo publica por la API. Hasta entonces
-- los consumidores siguen con las propiedades actuales (D8.2). Puntos a confirmar antes de publicar:
--   * fechas de vigencia legales (valid_from de las reglas fiscales);
--   * si IBKR y Bitso cobran IVA mexicano (aquí vat_applies = false);
--   * límites de los escalones: inclusivos o exclusivos (Bursanet "De 1 millón a 5 millones");
--   * redondeo e IVA de Actinver Trade (aquí HALF_UP_2 e IVA sobre la comisión redondeada).
-- created_by = usuario de sistema de la carga inicial.

INSERT INTO ratebook.publication (id, kind, scope_key, version, status, source_reference, source_url,
                                  source_captured_at, notes, created_by, created_at, idempotency_key,
                                  row_version) VALUES
    ('a0470000-0000-4000-8000-000000000001', 'TAX_RULES', 'MX', 1, 'DRAFT',
     'LIVA art. 1; LISR arts. 129 y 140', 'https://www.dof.gob.mx/', DATE '2026-11-29',
     'Carga inicial: verificar fechas de vigencia y publicar', '00000000-0000-4000-8000-000000000047',
     TIMESTAMPTZ '2026-11-29 00:00:00+00', 'seed-tax-mx', 0),
    ('a0470000-0000-4000-8000-000000000002', 'TAX_RULES', 'US', 1, 'DRAFT',
     'Tratado para evitar la doble imposición México-EUA; retención sin W-8BEN', 'https://www.irs.gov/',
     DATE '2026-11-29', 'Carga inicial: verificar fechas de vigencia y publicar',
     '00000000-0000-4000-8000-000000000047', TIMESTAMPTZ '2026-11-29 00:00:00+00', 'seed-tax-us', 0),
    ('a0470000-0000-4000-8000-000000000003', 'BROKER_FEES', 'GBM', 1, 'DRAFT',
     'GBM: ¿Qué comisiones cobran al invertir en GBM? (FAQ)',
     'https://gbm.com/faqs/que-comisiones-cobran-al-invertir-en-gbm', DATE '2026-11-29',
     'Carga inicial: confirmar límites de escalón y mercados (BMV/SIC) y publicar',
     '00000000-0000-4000-8000-000000000047', TIMESTAMPTZ '2026-11-29 00:00:00+00', 'seed-fees-gbm', 0),
    ('a0470000-0000-4000-8000-000000000004', 'BROKER_FEES', 'ACTINVER_TRADE', 1, 'DRAFT',
     'Bursanet de Actinver: Comisiones (PDF sin fecha)', 'https://www.actinver.com/', DATE '2026-11-29',
     'Carga inicial: confirmar límites, redondeo e IVA y publicar',
     '00000000-0000-4000-8000-000000000047', TIMESTAMPTZ '2026-11-29 00:00:00+00', 'seed-fees-actinver', 0),
    ('a0470000-0000-4000-8000-000000000005', 'BROKER_FEES', 'IBKR', 1, 'DRAFT',
     'Interactive Brokers: comisiones de acciones de EE. UU.', 'https://www.interactivebrokers.com/',
     DATE '2026-11-29', 'Carga inicial: confirmar IVA y publicar',
     '00000000-0000-4000-8000-000000000047', TIMESTAMPTZ '2026-11-29 00:00:00+00', 'seed-fees-ibkr', 0),
    ('a0470000-0000-4000-8000-000000000006', 'BROKER_FEES', 'BITSO', 1, 'DRAFT',
     'Bitso: Trading fees (maker/taker, mercados contra MXN)', 'https://bitso.com/', DATE '2026-11-29',
     'Carga inicial: confirmar IVA y límites de escalón y publicar',
     '00000000-0000-4000-8000-000000000047', TIMESTAMPTZ '2026-11-29 00:00:00+00', 'seed-fees-bitso', 0);

INSERT INTO ratebook.tax_rule (publication_id, line_no, concept, region, counterparty, condition, rate,
                               basis, period, valid_from, valid_to, legal_reference) VALUES
    ('a0470000-0000-4000-8000-000000000001', 1, 'VAT_ON_BROKERAGE', 'GENERAL', 'ANY', 'ANY', 0.16,
     'ON_COMMISSION', 'PER_TRANSACTION', DATE '2010-01-01', NULL, 'LIVA art. 1'),
    ('a0470000-0000-4000-8000-000000000001', 2, 'ISR_CEDULAR_EQUITY', 'GENERAL', 'ANY', 'ANY', 0.10,
     'ON_ANNUAL_NET_GAIN', 'ANNUAL', DATE '2014-01-01', NULL, 'LISR art. 129'),
    ('a0470000-0000-4000-8000-000000000001', 3, 'DIVIDEND_WITHHOLDING_MX', 'GENERAL', 'MX',
     'PROFITS_FROM_2014', 0.10, 'ON_GROSS_DIVIDEND', 'PER_PAYMENT', DATE '2014-01-01', NULL,
     'LISR art. 140'),
    ('a0470000-0000-4000-8000-000000000001', 4, 'DIVIDEND_WITHHOLDING_MX', 'GENERAL', 'US', 'ANY', 0.10,
     'ON_NET_AFTER_FOREIGN', 'PER_PAYMENT', DATE '2014-01-01', NULL, 'LISR art. 140'),
    ('a0470000-0000-4000-8000-000000000002', 1, 'DIVIDEND_WITHHOLDING_SOURCE', 'GENERAL', 'US',
     'TREATY_W8BEN', 0.10, 'ON_GROSS_DIVIDEND', 'PER_PAYMENT', DATE '2014-01-01', NULL,
     'Tratado MX-EUA'),
    ('a0470000-0000-4000-8000-000000000002', 2, 'DIVIDEND_WITHHOLDING_SOURCE', 'GENERAL', 'US',
     'NO_TREATY', 0.30, 'ON_GROSS_DIVIDEND', 'PER_PAYMENT', DATE '2014-01-01', NULL,
     'Retención sin W-8BEN');

INSERT INTO ratebook.plan (publication_id, line_no, plan_code, display_name, eligibility) VALUES
    ('a0470000-0000-4000-8000-000000000003', 1, 'STANDARD', 'GBM Trading MX', 'MX_RESIDENTS_ONLY'),
    ('a0470000-0000-4000-8000-000000000004', 1, 'STANDARD', 'Actinver Trade (Bursanet)', 'MX_RESIDENTS_ONLY'),
    ('a0470000-0000-4000-8000-000000000005', 1, 'PRO_TIERED', 'IBKR Pro escalonada', 'ANY'),
    ('a0470000-0000-4000-8000-000000000005', 2, 'PRO_FIXED', 'IBKR Pro fija', 'ANY'),
    ('a0470000-0000-4000-8000-000000000005', 3, 'LITE', 'IBKR Lite', 'US_RESIDENTS_ONLY'),
    ('a0470000-0000-4000-8000-000000000006', 1, 'STANDARD', 'Bitso', 'ANY');

INSERT INTO ratebook.fee_rule (publication_id, line_no, plan_code, market, instrument, component, side,
                               liquidity_role, tier_basis, tier_unit, tier_lower, tier_lower_inclusive,
                               tier_upper, tier_upper_inclusive, rate, amount, min_per_order,
                               max_pct_of_trade, currency, rounding, vat_applies, vat_base, valid_from,
                               valid_to) VALUES
    -- GBM: promedio operado de 3 meses (MXN).
    ('a0470000-0000-4000-8000-000000000003', 1, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'AVG_TRADED_3M', 'MXN', 0, TRUE, 1000000, TRUE, 0.0025, NULL, NULL, NULL, 'MXN', 'TRUNCATE_2', TRUE, 'RAW',
     DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000003', 2, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'AVG_TRADED_3M', 'MXN', 1000000, FALSE, 3000000, TRUE, 0.0020, NULL, NULL, NULL, 'MXN', 'TRUNCATE_2', TRUE,
     'RAW', DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000003', 3, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'AVG_TRADED_3M', 'MXN', 3000000, FALSE, 5000000, TRUE, 0.0015, NULL, NULL, NULL, 'MXN', 'TRUNCATE_2', TRUE,
     'RAW', DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000003', 4, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'AVG_TRADED_3M', 'MXN', 5000000, FALSE, 10000000, TRUE, 0.00125, NULL, NULL, NULL, 'MXN', 'TRUNCATE_2',
     TRUE, 'RAW', DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000003', 5, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'AVG_TRADED_3M', 'MXN', 10000000, FALSE, NULL, TRUE, 0.0010, NULL, NULL, NULL, 'MXN', 'TRUNCATE_2', TRUE,
     'RAW', DATE '2026-11-29', NULL),
    -- Actinver Trade: saldo acumulado por operaciones de 30 días hábiles bancarios (MXN).
    ('a0470000-0000-4000-8000-000000000004', 1, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'SUM_TRADED_30_BUSINESS_DAYS', 'MXN', 0, TRUE, 1000000, TRUE, 0.0025, NULL, NULL, NULL, 'MXN',
     'HALF_UP_2', TRUE, 'ROUNDED', DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000004', 2, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'SUM_TRADED_30_BUSINESS_DAYS', 'MXN', 1000000, FALSE, 5000000, TRUE, 0.0020, NULL, NULL, NULL, 'MXN',
     'HALF_UP_2', TRUE, 'ROUNDED', DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000004', 3, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'SUM_TRADED_30_BUSINESS_DAYS', 'MXN', 5000000, FALSE, 10000000, TRUE, 0.0015, NULL, NULL, NULL, 'MXN',
     'HALF_UP_2', TRUE, 'ROUNDED', DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000004', 4, 'STANDARD', 'MX_BMV', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'SUM_TRADED_30_BUSINESS_DAYS', 'MXN', 10000000, FALSE, NULL, TRUE, 0.0010, NULL, NULL, NULL, 'MXN',
     'HALF_UP_2', TRUE, 'ROUNDED', DATE '2026-11-29', NULL),
    -- IBKR Pro escalonada: USD por acción según acciones del mes; mín. 0.35, máx. 1 %.
    ('a0470000-0000-4000-8000-000000000005', 1, 'PRO_TIERED', 'US_EQUITY', 'ANY', 'COMMISSION_PER_SHARE', 'ANY',
     'ANY', 'SHARES_MONTH', 'SHARES', 0, TRUE, 300000, TRUE, 0.0035, NULL, 0.35, 0.01, 'USD', 'HALF_UP_2', FALSE,
     NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000005', 2, 'PRO_TIERED', 'US_EQUITY', 'ANY', 'COMMISSION_PER_SHARE', 'ANY',
     'ANY', 'SHARES_MONTH', 'SHARES', 300000, FALSE, 3000000, TRUE, 0.0020, NULL, 0.35, 0.01, 'USD', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000005', 3, 'PRO_TIERED', 'US_EQUITY', 'ANY', 'COMMISSION_PER_SHARE', 'ANY',
     'ANY', 'SHARES_MONTH', 'SHARES', 3000000, FALSE, 20000000, TRUE, 0.0015, NULL, 0.35, 0.01, 'USD',
     'HALF_UP_2', FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000005', 4, 'PRO_TIERED', 'US_EQUITY', 'ANY', 'COMMISSION_PER_SHARE', 'ANY',
     'ANY', 'SHARES_MONTH', 'SHARES', 20000000, FALSE, 100000000, TRUE, 0.0010, NULL, 0.35, 0.01, 'USD',
     'HALF_UP_2', FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000005', 5, 'PRO_TIERED', 'US_EQUITY', 'ANY', 'COMMISSION_PER_SHARE', 'ANY',
     'ANY', 'SHARES_MONTH', 'SHARES', 100000000, FALSE, NULL, TRUE, 0.0005, NULL, 0.35, 0.01, 'USD',
     'HALF_UP_2', FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000005', 6, 'PRO_TIERED', 'US_EQUITY', 'ANY', 'PASS_THROUGH', 'ANY', 'ANY',
     'NONE', NULL, NULL, TRUE, NULL, TRUE, NULL, NULL, NULL, NULL, 'USD', 'HALF_UP_2', FALSE, NULL,
     DATE '2026-11-29', NULL),
    -- IBKR Pro fija.
    ('a0470000-0000-4000-8000-000000000005', 7, 'PRO_FIXED', 'US_EQUITY', 'ANY', 'COMMISSION_PER_SHARE', 'ANY',
     'ANY', 'NONE', NULL, NULL, TRUE, NULL, TRUE, 0.005, NULL, 1.00, 0.01, 'USD', 'HALF_UP_2', FALSE, NULL,
     DATE '2026-11-29', NULL),
    -- IBKR Lite (solo residentes de EUA).
    ('a0470000-0000-4000-8000-000000000005', 8, 'LITE', 'US_EQUITY', 'ANY', 'COMMISSION_PCT', 'ANY', 'ANY',
     'NONE', NULL, NULL, TRUE, NULL, TRUE, 0, NULL, NULL, NULL, 'USD', 'HALF_UP_2', FALSE, NULL,
     DATE '2026-11-29', NULL),
    -- Bitso: maker/taker según volumen de 30 días (MXN).
    ('a0470000-0000-4000-8000-000000000006', 1, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 0, TRUE, 20000, FALSE, 0.0060, NULL, NULL, NULL, 'MXN', 'HALF_UP_2', FALSE,
     NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 2, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 20000, TRUE, 100000, TRUE, 0.0059, NULL, NULL, NULL, 'MXN', 'HALF_UP_2', FALSE,
     NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 3, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 100000, FALSE, 500000, TRUE, 0.0057, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 4, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 500000, FALSE, 1000000, TRUE, 0.0056, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 5, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 1000000, FALSE, 1500000, TRUE, 0.0055, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 6, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 1500000, FALSE, 5000000, TRUE, 0.0050, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 7, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 5000000, FALSE, 50000000, TRUE, 0.0045, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 8, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 50000000, FALSE, 150000000, TRUE, 0.0020, NULL, NULL, NULL, 'MXN',
     'HALF_UP_2', FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 9, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'MAKER', 'VOLUME_30D', 'MXN', 150000000, FALSE, NULL, TRUE, 0.0010, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 10, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 0, TRUE, 20000, FALSE, 0.0078, NULL, NULL, NULL, 'MXN', 'HALF_UP_2', FALSE,
     NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 11, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 20000, TRUE, 100000, TRUE, 0.0076, NULL, NULL, NULL, 'MXN', 'HALF_UP_2', FALSE,
     NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 12, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 100000, FALSE, 500000, TRUE, 0.00741, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 13, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 500000, FALSE, 1000000, TRUE, 0.00728, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 14, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 1000000, FALSE, 1500000, TRUE, 0.00715, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 15, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 1500000, FALSE, 5000000, TRUE, 0.0065, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 16, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 5000000, FALSE, 50000000, TRUE, 0.00585, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 17, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 50000000, FALSE, 150000000, TRUE, 0.0026, NULL, NULL, NULL, 'MXN',
     'HALF_UP_2', FALSE, NULL, DATE '2026-11-29', NULL),
    ('a0470000-0000-4000-8000-000000000006', 18, 'STANDARD', 'CRYPTO_MXN', 'CRYPTO', 'COMMISSION_PCT', 'ANY',
     'TAKER', 'VOLUME_30D', 'MXN', 150000000, FALSE, NULL, TRUE, 0.0013, NULL, NULL, NULL, 'MXN', 'HALF_UP_2',
     FALSE, NULL, DATE '2026-11-29', NULL);
