-- ADR-0052 R3b (enmienda 2026-12-12): el backend nunca crea un portafolio automáticamente.
-- El trigger de transición B4 sigue asignando el predeterminado a las filas sin portfolio_id, pero
-- si el usuario no tiene portafolios ya no crea "Mi portafolio": rechaza la fila. portfolio_id es
-- NOT NULL en ambas tablas, así que se reporta como not_null_violation (DataIntegrityViolation).
CREATE OR REPLACE FUNCTION portfolio_assign_default() RETURNS trigger AS $$
BEGIN
    IF NEW.portfolio_id IS NULL THEN
        SELECT p.portfolio_id INTO NEW.portfolio_id
        FROM portfolios p
        WHERE p.user_id = NEW.user_id AND p.is_default = TRUE AND p.deleted_at IS NULL;
        IF NEW.portfolio_id IS NULL THEN
            RAISE EXCEPTION 'PORTFOLIO_REQUIRED: el usuario % no tiene portafolios (ADR-0052 R3b)', NEW.user_id
                USING ERRCODE = 'not_null_violation';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
