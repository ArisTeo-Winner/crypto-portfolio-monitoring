-- ADR-0047 D6 (F2): sello de la tasa aplicada. Cuando el sistema calcula la comisión, el IVA o una
-- retención, guarda la tasa que usó y la versión del tarifario de la que salió. Publicar otra tasa
-- después nunca recalcula lo registrado: el sello dice con qué se calculó.
--
-- Sin llaves foráneas hacia ratebook (D0, Regla 1): la versión es solo un identificador.

ALTER TABLE transaction
    ADD COLUMN IF NOT EXISTS applied_commission_rate    NUMERIC(12, 8) NULL,
    ADD COLUMN IF NOT EXISTS applied_vat_rate           NUMERIC(9, 6)  NULL,
    ADD COLUMN IF NOT EXISTS applied_fee_publication_id UUID           NULL,
    ADD COLUMN IF NOT EXISTS applied_tax_publication_id UUID           NULL;

COMMENT ON COLUMN transaction.applied_commission_rate IS
    'Tasa de comisión con la que el sistema calculó la comisión (tarifario o comprobante); NULL si la capturó el usuario';
COMMENT ON COLUMN transaction.applied_fee_publication_id IS
    'Versión del tarifario del broker usada; NULL si la tasa vino del comprobante o de las propiedades';
COMMENT ON COLUMN transaction.applied_tax_publication_id IS
    'Versión de las reglas fiscales de la que salió applied_vat_rate';

-- Escalón del usuario (D2): suma o promedio de lo operado con un broker en una ventana de fechas.
CREATE INDEX IF NOT EXISTS idx_transaction_user_broker_date
    ON transaction (user_id, broker, transaction_date);

-- Sello por pago de dividendo: tasas de origen y local, condición del tratado y sus versiones.
ALTER TABLE dividend_detail
    ADD COLUMN IF NOT EXISTS withholding_condition      VARCHAR(16)   NULL
        CHECK (withholding_condition IN ('ANY', 'TREATY_W8BEN', 'NO_TREATY', 'PROFITS_FROM_2014')),
    ADD COLUMN IF NOT EXISTS source_withholding_rate    NUMERIC(9, 6) NULL,
    ADD COLUMN IF NOT EXISTS local_withholding_rate     NUMERIC(9, 6) NULL,
    ADD COLUMN IF NOT EXISTS source_rule_publication_id UUID          NULL,
    ADD COLUMN IF NOT EXISTS local_rule_publication_id  UUID          NULL;

COMMENT ON COLUMN dividend_detail.withholding_condition IS
    'Condición de la retención de origen aplicada (TREATY_W8BEN = 10 % EUA, NO_TREATY = 30 %)';
