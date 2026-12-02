-- ADR-0005 rev. 2026-11-29: motivo de REQUIERE_REVISION. NULL = sin motivo propio (la diferencia de
-- comisión contra el comprobante de ADR-0003, o ninguna revisión pendiente).
ALTER TABLE transaction
    ADD COLUMN IF NOT EXISTS review_reason VARCHAR(30) NULL
        CHECK (review_reason IN ('IVA_OUTSIDE_MX'));

COMMENT ON COLUMN transaction.review_reason IS
    'IVA_OUTSIDE_MX: IVA capturado en una operación fuera de México; se acepta y se avisa';
