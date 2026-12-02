-- ADR-0045 F1: lo que dice el comprobante. Las operaciones existentes quedan en NULL y siguen el
-- camino derivado (total_value ± fee), así que no cambia ningún costo ya calculado.
ALTER TABLE transaction
    ADD COLUMN IF NOT EXISTS settled_amount        NUMERIC(19, 4) NULL,
    ADD COLUMN IF NOT EXISTS reported_gross_amount NUMERIC(19, 4) NULL,
    ADD COLUMN IF NOT EXISTS settlement_adjustment NUMERIC(19, 4) NULL,
    ADD COLUMN IF NOT EXISTS settled_amount_source VARCHAR(20)    NULL
        CHECK (settled_amount_source IN ('BROKER_DOCUMENT', 'USER_ENTERED')),
    ADD COLUMN IF NOT EXISTS settlement_date       DATE           NULL;

ALTER TABLE transaction
    ADD CONSTRAINT transaction_settled_amount_non_negative
        CHECK (settled_amount IS NULL OR settled_amount >= 0),
    ADD CONSTRAINT transaction_settled_amount_has_source
        CHECK ((settled_amount IS NULL) = (settled_amount_source IS NULL));

COMMENT ON COLUMN transaction.settled_amount IS
    'Neto liquidado del comprobante, en valor absoluto y en la moneda de la operación: lo que salió en una compra, lo que entró en una venta o dividendo (ADR-0045 D1)';
COMMENT ON COLUMN transaction.reported_gross_amount IS
    'Bruto o principal del comprobante, si lo trae';
COMMENT ON COLUMN transaction.settlement_adjustment IS
    'Residuo de redondeo: commission + iva + other_fees + settlement_adjustment = fee (ADR-0045 D4)';
COMMENT ON COLUMN transaction.settled_amount_source IS
    'BROKER_DOCUMENT (importado) o USER_ENTERED (capturado); NULL sin neto';
COMMENT ON COLUMN transaction.settlement_date IS
    'Fecha de liquidación del comprobante; informativa, los cálculos usan la fecha de operación (ADR-0045 D8)';
