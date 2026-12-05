-- ADR-0049 F1: servicio de terminología financiera (módulo terminology), en su propio esquema.
-- Sin llaves foráneas fuera del esquema. Sin API de edición: todo cambio de término es una migración
-- nueva revisada en PR, que además inserta una fila en terminology.bundle_release (ADR-0049 D2).
CREATE SCHEMA IF NOT EXISTS terminology;

CREATE TABLE terminology.concept (
    id                 VARCHAR(100) PRIMARY KEY,
    status             VARCHAR(16)  NOT NULL,
    concept_version    VARCHAR(20)  NOT NULL,
    replaced_by        VARCHAR(100) REFERENCES terminology.concept (id),
    computation_method VARCHAR(300),
    source_fields      VARCHAR(300),
    inflation_adjusted BOOLEAN,
    CONSTRAINT ck_terminology_concept_id CHECK (id ~ '^fin(\.[a-z][A-Za-z]*)+$'),
    CONSTRAINT ck_terminology_concept_status
        CHECK (status IN ('DRAFT', 'APPROVED', 'DEPRECATED', 'RETIRED')),
    CONSTRAINT ck_terminology_concept_version CHECK (concept_version ~ '^\d+\.\d+\.\d+$'),
    -- Un concepto retirado debe decir qué lo reemplaza (FDR-03, 410 con replacedBy).
    CONSTRAINT ck_terminology_concept_retired_replacement
        CHECK (status <> 'RETIRED' OR replaced_by IS NOT NULL)
);

CREATE TABLE terminology.concept_variant (
    id             UUID         PRIMARY KEY,
    concept_id     VARCHAR(100) NOT NULL REFERENCES terminology.concept (id),
    locale         VARCHAR(8)   NOT NULL,
    region         VARCHAR(2),
    asset_class    VARCHAR(16),
    domain         VARCHAR(16),
    investor_level VARCHAR(16),
    label          VARCHAR(120) NOT NULL,
    short_label    VARCHAR(60),
    definition     VARCHAR(600) NOT NULL,
    CONSTRAINT ck_terminology_variant_locale CHECK (locale IN ('es', 'en')),
    CONSTRAINT ck_terminology_variant_region CHECK (region IS NULL OR region ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_terminology_variant_asset_class
        CHECK (asset_class IS NULL OR asset_class IN ('crypto', 'equity', 'etf', 'fixedIncome')),
    CONSTRAINT ck_terminology_variant_domain
        CHECK (domain IS NULL OR domain IN ('portfolio', 'transactions', 'reporting')),
    -- 'default' no se guarda: una variante sin nivel ya aplica a cualquiera.
    CONSTRAINT ck_terminology_variant_level
        CHECK (investor_level IS NULL
               OR investor_level IN ('beginner', 'intermediate', 'advanced', 'professional')),
    CONSTRAINT ck_terminology_variant_label CHECK (btrim(label) <> ''),
    CONSTRAINT ck_terminology_variant_short CHECK (short_label IS NULL OR btrim(short_label) <> ''),
    CONSTRAINT ck_terminology_variant_definition CHECK (btrim(definition) <> ''),
    -- Una sola variante por combinación de ejes: así la resolución nunca empata (ADR-0049 D3).
    CONSTRAINT uq_terminology_variant_axes UNIQUE NULLS NOT DISTINCT
        (concept_id, locale, region, asset_class, domain, investor_level)
);

CREATE TABLE terminology.concept_not_equivalent (
    id               UUID         PRIMARY KEY,
    concept_id       VARCHAR(100) NOT NULL REFERENCES terminology.concept (id),
    other_concept_id VARCHAR(100) NOT NULL REFERENCES terminology.concept (id),
    CONSTRAINT ck_terminology_not_equivalent_self CHECK (concept_id <> other_concept_id),
    CONSTRAINT uq_terminology_not_equivalent UNIQUE (concept_id, other_concept_id)
);

CREATE TABLE terminology.forbidden_term (
    id         UUID         PRIMARY KEY,
    locale     VARCHAR(8)   NOT NULL,
    region     VARCHAR(2),
    concept_id VARCHAR(100) REFERENCES terminology.concept (id),
    term       VARCHAR(120) NOT NULL,
    scope      VARCHAR(16)  NOT NULL,
    CONSTRAINT ck_terminology_forbidden_locale CHECK (locale IN ('es', 'en')),
    CONSTRAINT ck_terminology_forbidden_region CHECK (region IS NULL OR region ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_terminology_forbidden_scope CHECK (scope IN ('ALL_TEXT', 'LABEL_ONLY')),
    CONSTRAINT ck_terminology_forbidden_term CHECK (btrim(term) <> ''),
    CONSTRAINT uq_terminology_forbidden UNIQUE NULLS NOT DISTINCT
        (locale, region, concept_id, term)
);

CREATE TABLE terminology.bundle_release (
    version     VARCHAR(20)   PRIMARY KEY,
    released_at TIMESTAMPTZ   NOT NULL,
    changelog   VARCHAR(2000) NOT NULL,
    CONSTRAINT ck_terminology_bundle_release_version CHECK (version ~ '^\d+\.\d+\.\d+$')
);

-- ---------------------------------------------------------------------------------------------
-- Lote inicial: glosario v0.1 (frontend docs/product/financial-terminology/04-glossary-v0.md).
-- TODO en DRAFT: FT-03 no está firmado por el PO. La aprobación será otra migración (ADR-0049 D7).
-- El cálculo de los conceptos "en uso" sale de FDRS §6 y PRD §7.1.
-- ---------------------------------------------------------------------------------------------

INSERT INTO terminology.concept
    (id, status, concept_version, computation_method, source_fields, inflation_adjusted) VALUES
('fin.portfolio', 'DRAFT', '0.1.0', NULL, NULL, NULL),
('fin.cryptoWallet', 'DRAFT', '0.1.0', NULL, NULL, NULL),
('fin.invested.cumulative', 'DRAFT', '0.1.0',
 'Suma del efectivo de todas las compras, comisiones incluidas (ADR-0045 D3); incluye posiciones ya vendidas',
 'summary.costBasis,holdings-performance.costBasis', FALSE),
('fin.costBasis.open', 'DRAFT', '0.1.0',
 'Costo de las unidades en tenencia por costo promedio ponderado, comisiones incluidas',
 'entry.totalInvested', FALSE),
('fin.method.averageCost', 'DRAFT', '0.1.0',
 'Costo promedio ponderado de todas las unidades compradas', NULL, NULL),
('fin.method.fifo', 'DRAFT', '0.1.0',
 'Primeras entradas, primeras salidas: cada venta toma el costo de las unidades compradas primero', NULL, NULL),
('fin.pnl.unrealized', 'DRAFT', '0.1.0',
 'Valor actual menos el costo de la posición abierta',
 'entry.totalProfitLoss,summary.unrealizedPnl', FALSE),
('fin.pnl.realized', 'DRAFT', '0.1.0',
 'Efectivo de venta menos costo promedio por unidades vendidas',
 'summary.realizedPnl', FALSE),
('fin.pnl.allTime', 'DRAFT', '0.1.0',
 'Ganancia realizada más no realizada; no incluye dividendos',
 'summary.allTimeProfit,summary.allTimeProfitPercent', FALSE),
('fin.income.dividendsNet', 'DRAFT', '0.1.0',
 'Suma de dividendos netos: bruto menos retención',
 'summary.dividendIncome', FALSE),
('fin.income.stakingReward', 'DRAFT', '0.1.0', NULL, NULL, NULL),
('fin.return.total', 'DRAFT', '0.1.0',
 'Ganancia total más dividendos netos; el porcentaje es sobre el total invertido',
 'summary.totalReturn,summary.totalReturnPercent', FALSE),
('fin.shares', 'DRAFT', '0.1.0', NULL, NULL, NULL),
('fin.corporateAction.split', 'DRAFT', '0.1.0', NULL, NULL, NULL),
('fin.fixedIncome.government', 'DRAFT', '0.1.0', NULL, NULL, NULL);

INSERT INTO terminology.concept_variant
    (id, concept_id, locale, region, asset_class, label, short_label, definition) VALUES
-- 1.1 Portafolio y monedero
(gen_random_uuid(), 'fin.portfolio', 'es', NULL, NULL, 'Portafolio', 'Portafolio',
 'Conjunto de todas tus inversiones registradas en la app: cripto, acciones, ETFs y renta fija.'),
(gen_random_uuid(), 'fin.portfolio', 'en', NULL, NULL, 'Portfolio', 'Portfolio',
 'All the investments you track in the app: crypto, stocks, ETFs and fixed income.'),
(gen_random_uuid(), 'fin.cryptoWallet', 'es', NULL, NULL, 'Monedero cripto', 'Monedero',
 'Dirección o cuenta de cripto que conectas para importar tus movimientos. No es tu portafolio.'),
(gen_random_uuid(), 'fin.cryptoWallet', 'en', NULL, NULL, 'Crypto wallet', 'Wallet',
 'A crypto address or account you connect to import your activity. It is not your portfolio.'),
-- 1.2 Inversión y costo
(gen_random_uuid(), 'fin.invested.cumulative', 'es', NULL, NULL, 'Total invertido', 'Invertido',
 'Suma de lo que pagaste en todas tus compras, comisiones incluidas, incluso de posiciones que ya vendiste. No se ajusta por inflación.'),
(gen_random_uuid(), 'fin.invested.cumulative', 'en', NULL, NULL, 'Total invested', 'Invested',
 'Sum of what you paid across all your purchases, fees included, even for positions you have since sold. Not adjusted for inflation.'),
(gen_random_uuid(), 'fin.costBasis.open', 'es', NULL, NULL, 'Costo de posiciones abiertas', 'Costo abierto',
 'Lo que pagaste por las unidades que todavía tienes, calculado con costo promedio ponderado y comisiones incluidas.'),
(gen_random_uuid(), 'fin.costBasis.open', 'en', NULL, NULL, 'Cost of open positions', 'Open cost',
 'What you paid for the units you still hold, using weighted average cost and including fees.'),
(gen_random_uuid(), 'fin.method.averageCost', 'es', NULL, NULL, 'Costo promedio', 'Costo prom.',
 'Método que reparte el costo de tus compras de forma ponderada entre todas las unidades. Es el nombre del método, no de una cifra.'),
(gen_random_uuid(), 'fin.method.averageCost', 'en', NULL, NULL, 'Average cost', 'Avg. cost',
 'Method that spreads the cost of your purchases evenly, weighted across all units. Names the method, not a figure.'),
(gen_random_uuid(), 'fin.method.fifo', 'es', NULL, NULL, 'PEPS (primeras entradas, primeras salidas)', 'PEPS',
 'Método que asigna a cada venta el costo de las unidades compradas primero.'),
(gen_random_uuid(), 'fin.method.fifo', 'en', NULL, NULL, 'FIFO (first in, first out)', 'FIFO',
 'Method that assigns each sale the cost of the units bought first.'),
-- 1.3 Ganancias y rendimiento
(gen_random_uuid(), 'fin.pnl.unrealized', 'es', NULL, NULL, 'Ganancia no realizada', 'No realizada',
 'Diferencia entre el valor actual de lo que tienes y lo que pagaste por ello. Puede ser negativa.'),
(gen_random_uuid(), 'fin.pnl.unrealized', 'en', NULL, NULL, 'Unrealized gain', 'Unrealized',
 'Difference between the current value of what you hold and what you paid for it. Can be negative.'),
(gen_random_uuid(), 'fin.pnl.realized', 'es', NULL, NULL, 'Ganancia realizada', 'Realizada',
 'Ganancia o pérdida que ya concretaste al vender, calculada con costo promedio.'),
(gen_random_uuid(), 'fin.pnl.realized', 'en', NULL, NULL, 'Realized gain', 'Realized',
 'Gain or loss you locked in by selling, calculated with average cost.'),
(gen_random_uuid(), 'fin.pnl.allTime', 'es', NULL, NULL, 'Ganancia total', 'Ganancia total',
 'Ganancia realizada más no realizada. No incluye dividendos.'),
(gen_random_uuid(), 'fin.pnl.allTime', 'en', NULL, NULL, 'All-time profit', 'All-time',
 'Realized plus unrealized gain. Excludes dividends.'),
(gen_random_uuid(), 'fin.income.dividendsNet', 'es', NULL, NULL, 'Dividendos netos', 'Dividendos',
 'Dividendos recibidos después de la retención de impuestos.'),
(gen_random_uuid(), 'fin.income.dividendsNet', 'en', NULL, NULL, 'Net dividends', 'Dividends',
 'Dividends received after tax withholding.'),
(gen_random_uuid(), 'fin.income.stakingReward', 'es', NULL, NULL, 'Recompensa de staking', 'Staking',
 'Cripto que recibes por bloquear tus monedas para validar una red.'),
(gen_random_uuid(), 'fin.income.stakingReward', 'en', NULL, NULL, 'Staking reward', 'Staking',
 'Crypto you receive for locking your coins to help validate a network.'),
(gen_random_uuid(), 'fin.return.total', 'es', NULL, NULL, 'Rendimiento total', 'Rendimiento',
 'Ganancia total más dividendos netos, sobre el total invertido.'),
(gen_random_uuid(), 'fin.return.total', 'en', NULL, NULL, 'Total return', 'Return',
 'All-time profit plus net dividends, relative to total invested.'),
-- 1.4 Instrumentos y eventos
(gen_random_uuid(), 'fin.shares', 'es', NULL, NULL, 'Títulos', 'Títulos',
 'Unidades de una acción o ETF que posees.'),
(gen_random_uuid(), 'fin.shares', 'es', NULL, 'crypto', 'Unidades', 'Unidades',
 'Cantidad de una criptomoneda que posees.'),
(gen_random_uuid(), 'fin.shares', 'en', NULL, NULL, 'Shares', 'Shares',
 'Units of a stock or ETF you own.'),
(gen_random_uuid(), 'fin.shares', 'en', NULL, 'crypto', 'Units', 'Units',
 'Amount of a cryptocurrency you own.'),
(gen_random_uuid(), 'fin.corporateAction.split', 'es', NULL, NULL, 'Split (división de títulos)', 'Split',
 'Cambio en el número de títulos que tienes sin cambiar el valor total de tu inversión.'),
(gen_random_uuid(), 'fin.corporateAction.split', 'en', NULL, NULL, 'Stock split', 'Split',
 'A change in the number of shares you hold that does not change your investment''s total value.'),
(gen_random_uuid(), 'fin.fixedIncome.government', 'es', 'MX', NULL, 'CETES', 'CETES',
 'Certificados de la Tesorería de la Federación: deuda del gobierno de México a corto plazo.'),
(gen_random_uuid(), 'fin.fixedIncome.government', 'es', NULL, NULL, 'Bonos gubernamentales', 'Bonos',
 'Deuda emitida por un gobierno que paga un rendimiento.'),
(gen_random_uuid(), 'fin.fixedIncome.government', 'en', NULL, NULL, 'Government bonds', 'Bonds',
 'Debt issued by a government that pays a yield.');

-- Pares que no deben confundirse (PRD §7.1, glosario §1.2 y §1.3), en ambos sentidos.
INSERT INTO terminology.concept_not_equivalent (id, concept_id, other_concept_id) VALUES
(gen_random_uuid(), 'fin.invested.cumulative', 'fin.costBasis.open'),
(gen_random_uuid(), 'fin.costBasis.open', 'fin.invested.cumulative'),
(gen_random_uuid(), 'fin.costBasis.open', 'fin.method.averageCost'),
(gen_random_uuid(), 'fin.method.averageCost', 'fin.costBasis.open'),
(gen_random_uuid(), 'fin.pnl.unrealized', 'fin.pnl.allTime'),
(gen_random_uuid(), 'fin.pnl.allTime', 'fin.pnl.unrealized'),
(gen_random_uuid(), 'fin.pnl.allTime', 'fin.return.total'),
(gen_random_uuid(), 'fin.return.total', 'fin.pnl.allTime'),
(gen_random_uuid(), 'fin.income.dividendsNet', 'fin.income.stakingReward'),
(gen_random_uuid(), 'fin.income.stakingReward', 'fin.income.dividendsNet'),
(gen_random_uuid(), 'fin.portfolio', 'fin.cryptoWallet'),
(gen_random_uuid(), 'fin.cryptoWallet', 'fin.portfolio');

-- Prohibidos (glosario §1.1 y §1.2).
INSERT INTO terminology.forbidden_term (id, locale, region, concept_id, term, scope) VALUES
(gen_random_uuid(), 'es', NULL, NULL, 'cartera', 'ALL_TEXT'),
(gen_random_uuid(), 'es', NULL, NULL, 'wallet', 'ALL_TEXT'),
(gen_random_uuid(), 'es', NULL, 'fin.portfolio', 'portfolio', 'ALL_TEXT'),
-- El costo fiscal en MX se actualiza por inflación; estas cifras no.
(gen_random_uuid(), 'es', 'MX', 'fin.invested.cumulative', 'costo fiscal', 'ALL_TEXT'),
(gen_random_uuid(), 'es', 'MX', 'fin.invested.cumulative', 'costo base', 'ALL_TEXT'),
(gen_random_uuid(), 'es', 'MX', 'fin.invested.cumulative', 'costo comprobado de adquisición', 'ALL_TEXT'),
(gen_random_uuid(), 'es', 'MX', 'fin.costBasis.open', 'costo fiscal', 'ALL_TEXT'),
(gen_random_uuid(), 'es', 'MX', 'fin.costBasis.open', 'costo base', 'ALL_TEXT'),
(gen_random_uuid(), 'es', 'MX', 'fin.costBasis.open', 'costo comprobado de adquisición', 'ALL_TEXT'),
-- "Costo promedio" nombra el método, nunca una cifra; sí puede aparecer en una definición.
(gen_random_uuid(), 'es', NULL, 'fin.invested.cumulative', 'costo promedio', 'LABEL_ONLY'),
(gen_random_uuid(), 'es', NULL, 'fin.costBasis.open', 'costo promedio', 'LABEL_ONLY');

INSERT INTO terminology.bundle_release (version, released_at, changelog) VALUES
('1.0.0', TIMESTAMPTZ '2026-12-03 00:00:00+00',
 'Forma v1 del paquete (FDR-01). Lote inicial del glosario v0.1 (FT-03): 15 conceptos en DRAFT; '
 || 'ninguno se sirve hasta la firma del PO.');
