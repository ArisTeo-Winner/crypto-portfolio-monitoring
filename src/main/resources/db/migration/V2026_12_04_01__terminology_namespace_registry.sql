-- ADR-0050 F1: registro de espacios de nombres de la terminología y su dueño de significado (D2).
-- El espacio es siempre el segundo segmento del ID (fin.<espacio>[.<nombre>]); los IDs de un solo
-- segmento (fin.portfolio, fin.shares) son su propio espacio y no se renombran (ADR-0049).
-- No cambia ninguna etiqueta ni definición, así que no publica versión nueva del paquete.
-- Un espacio o un dueño nuevo es una migración nueva que acompaña una enmienda al ADR-0050.
CREATE TABLE terminology.concept_namespace (
    namespace     VARCHAR(40)  PRIMARY KEY,
    owner_context VARCHAR(40)  NOT NULL,
    description   VARCHAR(300) NOT NULL,
    CONSTRAINT ck_terminology_namespace_name CHECK (namespace ~ '^[a-z][A-Za-z]*$'),
    -- Solo módulos que existen. Un módulo nuevo (p. ej. filings) entra con su propia migración.
    CONSTRAINT ck_terminology_namespace_owner CHECK (owner_context IN (
        'asset', 'marketdata', 'portfolio', 'transaction', 'tax', 'ratebook',
        'statementimport', 'user')),
    CONSTRAINT ck_terminology_namespace_description CHECK (btrim(description) <> '')
);

INSERT INTO terminology.concept_namespace (namespace, owner_context, description) VALUES
('portfolio', 'portfolio', 'El portafolio como agregado de posiciones del usuario'),
('cryptoWallet', 'portfolio', 'Nombre retirado del portafolio; se conserva para responder 410 con su reemplazo'),
('invested', 'portfolio', 'Efectivo invertido acumulado'),
('costBasis', 'portfolio', 'Costo de las posiciones; tax solo lo consume'),
('method', 'portfolio', 'Métodos de costeo (promedio, FIFO)'),
('pnl', 'portfolio', 'Ganancias y pérdidas realizadas y no realizadas'),
('return', 'portfolio', 'Rendimientos del portafolio'),
('income', 'transaction', 'Ingresos recibidos: dividendos y recompensas de staking'),
('corporateAction', 'marketdata', 'Tipos de eventos corporativos; el evento concreto es un hecho de marketdata'),
('fixedIncome', 'asset', 'Clases de renta fija del catálogo de activos'),
('shares', 'asset', 'Unidad de tenencia de un valor del catálogo');

-- El espacio se deriva del ID y la llave foránea impide un concepto sin dueño registrado.
ALTER TABLE terminology.concept
    ADD COLUMN namespace VARCHAR(40)
        GENERATED ALWAYS AS (split_part(id, '.', 2)::VARCHAR(40)) STORED;

ALTER TABLE terminology.concept
    ADD CONSTRAINT fk_terminology_concept_namespace
        FOREIGN KEY (namespace) REFERENCES terminology.concept_namespace (namespace);
