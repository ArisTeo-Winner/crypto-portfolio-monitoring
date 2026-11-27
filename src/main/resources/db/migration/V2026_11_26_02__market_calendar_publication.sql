-- ADR-0043 (ADR-0042 F2): calendario oficial publicado por un administrador y ajustes de un día.
-- Las publicaciones son inmutables y versionadas; solo una vigente por mercado y año.

CREATE TABLE IF NOT EXISTS market_calendar_publication (
    id                 UUID         PRIMARY KEY,
    market             VARCHAR(16)  NOT NULL,
    calendar_year      SMALLINT     NOT NULL,
    version            INTEGER      NOT NULL,
    status             VARCHAR(16)  NOT NULL,
    source_url         VARCHAR(512) NOT NULL,
    source_captured_at DATE         NOT NULL,
    evidence_sha256    VARCHAR(64)  NULL,
    notes              VARCHAR(500) NULL,
    created_by         UUID         NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    published_by       UUID         NULL,
    published_at       TIMESTAMPTZ  NULL,
    closed_by          UUID         NULL,
    closed_at          TIMESTAMPTZ  NULL,
    close_reason       VARCHAR(500) NULL,
    supersedes_id      UUID         NULL REFERENCES market_calendar_publication (id),
    idempotency_key    VARCHAR(80)  NULL,
    row_version        BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_mcp_version UNIQUE (market, calendar_year, version),
    CONSTRAINT uq_mcp_idempotency UNIQUE (created_by, idempotency_key),
    CONSTRAINT ck_mcp_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'DISCARDED'))
);

-- Una sola publicación vigente por mercado y año.
CREATE UNIQUE INDEX IF NOT EXISTS ux_mcp_one_published
    ON market_calendar_publication (market, calendar_year) WHERE status = 'PUBLISHED';

CREATE TABLE IF NOT EXISTS market_calendar_publication_day (
    publication_id UUID         NOT NULL REFERENCES market_calendar_publication (id),
    holiday_date   DATE         NOT NULL,
    name           VARCHAR(120) NOT NULL,
    early_close    TIME         NULL,
    PRIMARY KEY (publication_id, holiday_date)
);

CREATE TABLE IF NOT EXISTS market_calendar_override (
    id              UUID         PRIMARY KEY,
    market          VARCHAR(16)  NOT NULL,
    override_date   DATE         NOT NULL,
    verdict         VARCHAR(16)  NOT NULL,
    early_close     TIME         NULL,
    reason          VARCHAR(500) NOT NULL,
    evidence_url    VARCHAR(512) NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    created_by      UUID         NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    revoked_by      UUID         NULL,
    revoked_at      TIMESTAMPTZ  NULL,
    revoke_reason   VARCHAR(500) NULL,
    idempotency_key VARCHAR(80)  NULL,
    row_version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_mco_idempotency UNIQUE (created_by, idempotency_key),
    CONSTRAINT ck_mco_verdict CHECK (verdict IN ('CLOSED', 'EARLY_CLOSE', 'OPEN')),
    CONSTRAINT ck_mco_status CHECK (status IN ('ACTIVE', 'REVOKED')),
    CONSTRAINT ck_mco_early_close CHECK ((verdict = 'EARLY_CLOSE') = (early_close IS NOT NULL))
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_mco_one_active
    ON market_calendar_override (market, override_date) WHERE status = 'ACTIVE';

-- Auditoría de las acciones de administración del calendario (ADR-0043 D5).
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
  'MARKET_CALENDAR_ACTION_FAILED'
));
