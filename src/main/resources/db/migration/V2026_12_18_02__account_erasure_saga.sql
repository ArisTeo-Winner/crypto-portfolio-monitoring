-- ADR-0058 F2: saga de borrado por módulo.

-- Lápida: la fila users nunca se borra; se anonimiza y se sella la fecha.
ALTER TABLE users ADD COLUMN IF NOT EXISTS erased_at TIMESTAMPTZ;

-- Avance de la saga: un módulo a la vez, con reintento y una sola alerta.
ALTER TABLE account_deletion_request ADD COLUMN IF NOT EXISTS dispatched_module VARCHAR(40);
ALTER TABLE account_deletion_request ADD COLUMN IF NOT EXISTS dispatched_at TIMESTAMPTZ;
ALTER TABLE account_deletion_request ADD COLUMN IF NOT EXISTS dispatch_attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE account_deletion_request ADD COLUMN IF NOT EXISTS alerted_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_account_deletion_request_erasing
    ON account_deletion_request (dispatched_at)
    WHERE status = 'ERASING';

-- La cascada SQL de portfolios era un acoplamiento oculto con el módulo user: ahora cada módulo
-- borra lo suyo y la fila users no se borra nunca (ADR-0058 D4).
ALTER TABLE portfolios DROP CONSTRAINT IF EXISTS fk_portfolios_user;
ALTER TABLE portfolios ADD CONSTRAINT fk_portfolios_user
    FOREIGN KEY (user_id) REFERENCES users (id);
