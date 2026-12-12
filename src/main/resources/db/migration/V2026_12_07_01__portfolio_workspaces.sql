-- ADR-0052 / FDRS Portfolio Workspaces (F1)
-- 1. Agregado Portfolio como espacio de trabajo independiente del usuario (sin interpretar nombres)
-- 2. Idempotencia en creación de portafolios (R12)
-- 3. users.last_active_portfolio_id (FDR-15)
-- 4. Pertenencia obligatoria de transaction y portfolio_entry a portfolio_id + borrado lógico coordinado (R8)
-- 5. Backfill por asset_type existente por usuario (Q1) o "Mi portafolio" si el usuario no tiene operaciones

CREATE TABLE IF NOT EXISTS portfolios (
    portfolio_id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    name VARCHAR(40) NOT NULL,
    icon_type VARCHAR(16) NOT NULL,
    icon_emoji VARCHAR(16),
    color_token INTEGER NOT NULL,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    was_default BOOLEAN NOT NULL DEFAULT FALSE,
    include_in_overview BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INTEGER NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    deleted_at TIMESTAMP WITH TIME ZONE,
    purge_after TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_portfolios_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_portfolios_name_plain
        CHECK (BTRIM(name) <> '' AND char_length(BTRIM(name)) <= 40 AND name !~ '[<>]'),
    CONSTRAINT ck_portfolios_icon_type
        CHECK (icon_type IN ('GENERATED', 'EMOJI')),
    CONSTRAINT ck_portfolios_color_token
        CHECK (color_token BETWEEN 1 AND 12)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_portfolios_active_user_name
    ON portfolios (user_id, LOWER(BTRIM(name)))
    WHERE deleted_at IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_portfolios_active_user_default
    ON portfolios (user_id)
    WHERE is_default = TRUE AND deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_portfolios_user_active_order
    ON portfolios (user_id, sort_order)
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_portfolios_purge_after
    ON portfolios (purge_after)
    WHERE deleted_at IS NOT NULL;

CREATE TABLE IF NOT EXISTS portfolio_idempotency_keys (
    record_id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    operation_scope VARCHAR(160) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL,
    result_portfolio_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_portfolio_idempotency_user_scope_key
        UNIQUE (user_id, operation_scope, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_portfolio_idempotency_expires_at
    ON portfolio_idempotency_keys (expires_at);

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS last_active_portfolio_id VARCHAR(36);

ALTER TABLE transaction
    ADD COLUMN IF NOT EXISTS portfolio_id UUID,
    ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE portfolio_entry
    ADD COLUMN IF NOT EXISTS portfolio_id UUID;

ALTER TABLE statement_import_job
    ADD COLUMN IF NOT EXISTS portfolio_id UUID;

-- Backfill Q1: un portafolio por cada asset_type existente por usuario (en orden canónico),
-- y "Mi portafolio" para usuarios sin transacciones.
DO $$
DECLARE
    u_rec RECORD;
    t_rec RECORD;
    new_pid UUID;
    idx INTEGER;
    mapped_name VARCHAR(40);
    now_ts TIMESTAMP WITH TIME ZONE := NOW();
BEGIN
    CREATE TEMP TABLE IF NOT EXISTS _portfolio_backfill_map (
        user_id UUID NOT NULL,
        asset_type VARCHAR(30) NOT NULL,
        portfolio_id UUID NOT NULL,
        PRIMARY KEY (user_id, asset_type)
    ) ON COMMIT DROP;

    FOR u_rec IN SELECT id FROM users LOOP
        IF EXISTS (SELECT 1 FROM portfolios p WHERE p.user_id = u_rec.id AND p.deleted_at IS NULL) THEN
            CONTINUE;
        END IF;

        idx := 0;
        FOR t_rec IN
            SELECT atype
            FROM (
                SELECT DISTINCT UPPER(TRIM(asset_type)) AS atype
                FROM (
                    SELECT asset_type FROM transaction WHERE user_id = u_rec.id
                    UNION
                    SELECT asset_type FROM portfolio_entry WHERE user_id = u_rec.id
                ) src
            ) d
            ORDER BY
                CASE atype
                    WHEN 'CRYPTO' THEN 1
                    WHEN 'STOCK' THEN 2
                    WHEN 'ETF' THEN 3
                    WHEN 'GOVERNMENT_BOND' THEN 4
                    WHEN 'CORPORATE_BOND' THEN 5
                    WHEN 'INDEX' THEN 6
                    WHEN 'FOREX' THEN 7
                    ELSE 99
                END,
                atype
        LOOP
            mapped_name := CASE t_rec.atype
                WHEN 'CRYPTO' THEN 'Crypto'
                WHEN 'STOCK' THEN 'Stocks'
                WHEN 'ETF' THEN 'ETFs'
                WHEN 'GOVERNMENT_BOND' THEN 'Bonos'
                WHEN 'CORPORATE_BOND' THEN 'Bonos Corp.'
                WHEN 'INDEX' THEN 'Indices'
                WHEN 'FOREX' THEN 'Forex'
                ELSE LEFT(INITCAP(REPLACE(t_rec.atype, '_', ' ')), 40)
            END;

            new_pid := gen_random_uuid();
            INSERT INTO portfolios (
                portfolio_id, user_id, name, icon_type, icon_emoji, color_token,
                is_default, was_default, include_in_overview, sort_order,
                created_at, updated_at, deleted_at, purge_after
            ) VALUES (
                new_pid,
                u_rec.id,
                mapped_name,
                'GENERATED',
                NULL,
                ((idx % 12) + 1),
                (idx = 0),
                FALSE,
                TRUE,
                idx,
                now_ts,
                now_ts,
                NULL,
                NULL
            );

            INSERT INTO _portfolio_backfill_map (user_id, asset_type, portfolio_id)
            VALUES (u_rec.id, t_rec.atype, new_pid)
            ON CONFLICT DO NOTHING;

            idx := idx + 1;
        END LOOP;

        IF idx = 0 THEN
            INSERT INTO portfolios (
                portfolio_id, user_id, name, icon_type, icon_emoji, color_token,
                is_default, was_default, include_in_overview, sort_order,
                created_at, updated_at, deleted_at, purge_after
            ) VALUES (
                gen_random_uuid(),
                u_rec.id,
                'Mi portafolio',
                'GENERATED',
                NULL,
                1,
                TRUE,
                FALSE,
                TRUE,
                0,
                now_ts,
                now_ts,
                NULL,
                NULL
            );
        END IF;
    END LOOP;

    UPDATE transaction t
    SET portfolio_id = m.portfolio_id
    FROM _portfolio_backfill_map m
    WHERE t.portfolio_id IS NULL
      AND t.user_id = m.user_id
      AND UPPER(TRIM(t.asset_type)) = m.asset_type;

    UPDATE transaction t
    SET portfolio_id = p.portfolio_id
    FROM portfolios p
    WHERE t.portfolio_id IS NULL
      AND t.user_id = p.user_id
      AND p.is_default = TRUE
      AND p.deleted_at IS NULL;

    UPDATE portfolio_entry pe
    SET portfolio_id = m.portfolio_id
    FROM _portfolio_backfill_map m
    WHERE pe.portfolio_id IS NULL
      AND pe.user_id = m.user_id
      AND UPPER(TRIM(pe.asset_type)) = m.asset_type;

    UPDATE portfolio_entry pe
    SET portfolio_id = p.portfolio_id
    FROM portfolios p
    WHERE pe.portfolio_id IS NULL
      AND pe.user_id = p.user_id
      AND p.is_default = TRUE
      AND p.deleted_at IS NULL;
END $$;

ALTER TABLE transaction
    ALTER COLUMN portfolio_id SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_transaction_portfolio'
    ) THEN
        ALTER TABLE transaction
            ADD CONSTRAINT fk_transaction_portfolio
                FOREIGN KEY (portfolio_id) REFERENCES portfolios (portfolio_id);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_transaction_user_portfolio_active
    ON transaction (user_id, portfolio_id, transaction_date)
    WHERE deleted_at IS NULL;

ALTER TABLE portfolio_entry
    ALTER COLUMN portfolio_id SET NOT NULL;

DO $$
DECLARE
    old_constraint text;
BEGIN
    FOR old_constraint IN
        SELECT c.conname
        FROM pg_constraint c
        WHERE c.conrelid = 'portfolio_entry'::regclass
          AND c.contype = 'u'
          AND (
              SELECT array_agg(a.attname::text ORDER BY a.attname)
              FROM unnest(c.conkey) AS k(attnum)
              JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum
          ) = ARRAY['asset_symbol', 'position_currency', 'user_id']
    LOOP
        EXECUTE format('ALTER TABLE portfolio_entry DROP CONSTRAINT %I', old_constraint);
    END LOOP;
END $$;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_portfolio_entry_portfolio'
    ) THEN
        ALTER TABLE portfolio_entry
            ADD CONSTRAINT fk_portfolio_entry_portfolio
                FOREIGN KEY (portfolio_id) REFERENCES portfolios (portfolio_id);
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'uq_portfolio_entry_portfolio_symbol_currency'
    ) THEN
        ALTER TABLE portfolio_entry
            ADD CONSTRAINT uq_portfolio_entry_portfolio_symbol_currency
                UNIQUE (portfolio_id, asset_symbol, position_currency);
    END IF;
END $$;

-- Transición B4 (ADR-0052 §2.1): mientras los clientes legacy no envíen portfolioId, una fila nueva
-- sin portafolio cae en el predeterminado del usuario. Se retira en F4 (portfolioId obligatorio).
CREATE OR REPLACE FUNCTION portfolio_assign_default() RETURNS trigger AS $$
BEGIN
    IF NEW.portfolio_id IS NULL THEN
        SELECT p.portfolio_id INTO NEW.portfolio_id
        FROM portfolios p
        WHERE p.user_id = NEW.user_id AND p.is_default = TRUE AND p.deleted_at IS NULL;
        IF NEW.portfolio_id IS NULL THEN
            -- Usuario sin portafolios (R3): nace "Mi portafolio".
            INSERT INTO portfolios (
                portfolio_id, user_id, name, icon_type, color_token, is_default, was_default,
                include_in_overview, sort_order, created_at, updated_at)
            VALUES (
                gen_random_uuid(), NEW.user_id, 'Mi portafolio', 'GENERATED', 1, TRUE, FALSE,
                TRUE, 0, NOW(), NOW())
            RETURNING portfolio_id INTO NEW.portfolio_id;
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_transaction_default_portfolio ON transaction;
CREATE TRIGGER trg_transaction_default_portfolio
    BEFORE INSERT ON transaction
    FOR EACH ROW EXECUTE FUNCTION portfolio_assign_default();

DROP TRIGGER IF EXISTS trg_portfolio_entry_default_portfolio ON portfolio_entry;
CREATE TRIGGER trg_portfolio_entry_default_portfolio
    BEFORE INSERT ON portfolio_entry
    FOR EACH ROW EXECUTE FUNCTION portfolio_assign_default();

-- Auditoría de workspaces (ADR-0052)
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
  'RATEBOOK_ACTION_FAILED',
  'PORTFOLIO_CREATED',
  'PORTFOLIO_UPDATED',
  'PORTFOLIO_DELETED',
  'PORTFOLIO_RESTORED',
  'PORTFOLIO_ACTION_FAILED'
));
