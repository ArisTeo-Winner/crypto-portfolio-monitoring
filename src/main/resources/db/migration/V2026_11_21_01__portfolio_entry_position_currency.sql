-- ADR-0032 D2: la posición se identifica por usuario + símbolo + moneda. NVDA comprada en pesos
-- (SIC) y NVDA comprada en dólares (NASDAQ) son dos posiciones, cada una con su costo en su moneda.
--
-- Las filas existentes se marcan USD porque el motor anterior guardaba todos sus importes en
-- dólares (convertía las compras en pesos con el tipo de cambio de su fecha). Así cada fila queda
-- con la moneda real de sus importes; la siguiente reconciliación del usuario crea la posición en
-- pesos y borra la de dólares si ya no tiene operaciones en esa moneda.

ALTER TABLE portfolio_entry
    ADD COLUMN IF NOT EXISTS position_currency VARCHAR(3) NOT NULL DEFAULT 'USD';

-- La única de (user_id, asset_symbol) se llama uq_portfolio_entry_user_symbol desde V1, pero una
-- tabla creada antes por Hibernate la tiene con otro nombre: se busca por sus columnas.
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
          ) = ARRAY['asset_symbol', 'user_id']
    LOOP
        EXECUTE format('ALTER TABLE portfolio_entry DROP CONSTRAINT %I', old_constraint);
    END LOOP;
END $$;

ALTER TABLE portfolio_entry
    ADD CONSTRAINT uq_portfolio_entry_user_symbol_currency
        UNIQUE (user_id, asset_symbol, position_currency);
