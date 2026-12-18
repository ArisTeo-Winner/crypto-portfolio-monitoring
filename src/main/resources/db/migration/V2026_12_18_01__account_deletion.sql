-- ADR-0058 F1: eliminación de cuenta con verificación por correo y periodo de gracia.

ALTER TABLE users ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE';

ALTER TABLE users ADD CONSTRAINT users_status_check
CHECK (status IN ('ACTIVE', 'DELETION_PENDING', 'ERASING', 'ERASED'));

-- Del token de cancelación solo se guarda su HMAC; se borra al usarlo (un solo uso).
CREATE TABLE IF NOT EXISTS account_deletion_request (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL,
    channel VARCHAR(10) NOT NULL,
    locale VARCHAR(5) NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL,
    scheduled_for TIMESTAMPTZ NOT NULL,
    cancelled_at TIMESTAMPTZ,
    erasure_started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    cancel_token_hash VARCHAR(64),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_account_deletion_request_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT account_deletion_request_status_check
        CHECK (status IN ('DELETION_PENDING', 'CANCELLED', 'ERASING', 'ERASED'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_account_deletion_request_cancel_token
    ON account_deletion_request (cancel_token_hash)
    WHERE cancel_token_hash IS NOT NULL;

-- Una sola solicitud abierta por usuario: dos confirmaciones simultáneas no crean dos.
CREATE UNIQUE INDEX IF NOT EXISTS uq_account_deletion_request_open
    ON account_deletion_request (user_id)
    WHERE status IN ('DELETION_PENDING', 'ERASING');

CREATE INDEX IF NOT EXISTS idx_account_deletion_request_due
    ON account_deletion_request (scheduled_for)
    WHERE status = 'DELETION_PENDING';

-- Avance del borrado por módulo (lo llena la saga de F2).
CREATE TABLE IF NOT EXISTS account_erasure_step (
    request_id UUID NOT NULL,
    module VARCHAR(40) NOT NULL,
    status VARCHAR(20) NOT NULL,
    erased_at TIMESTAMPTZ,
    CONSTRAINT pk_account_erasure_step PRIMARY KEY (request_id, module),
    CONSTRAINT fk_account_erasure_step_request
        FOREIGN KEY (request_id) REFERENCES account_deletion_request (id)
);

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
  'PORTFOLIO_ACTION_FAILED',
  'PASSWORD_RESET_REQUESTED',
  'PASSWORD_RESET_SUCCESS',
  'PASSWORD_RESET_FAILED',
  'PASSWORD_CHANGED',
  'EMAIL_VERIFIED',
  'EMAIL_VERIFICATION_FAILED',
  'ACCOUNT_DELETION_REQUESTED',
  'ACCOUNT_DELETION_CODE_FAILED',
  'ACCOUNT_DELETION_CONFIRMED',
  'ACCOUNT_DELETION_CANCELLED',
  'ACCOUNT_ERASURE_COMPLETED',
  'ACCOUNT_ERASURE_FAILED'
));
