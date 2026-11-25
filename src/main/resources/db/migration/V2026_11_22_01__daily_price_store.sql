-- ADR-0034 rev. 2: cierres diarios de sesiones terminadas, una sola vez por mercado, símbolo y fecha.
-- market = US (dólares) o MX (BMV, pesos); el cierre es crudo y los splits se ajustan al leer.
CREATE TABLE IF NOT EXISTS daily_price_bar (
    market      VARCHAR(4)     NOT NULL,
    symbol      VARCHAR(30)    NOT NULL,
    bar_date    DATE           NOT NULL,
    close       NUMERIC(20, 8) NOT NULL,
    currency    VARCHAR(3)     NOT NULL,
    provider    VARCHAR(40)    NOT NULL,
    fetched_at  TIMESTAMPTZ    NOT NULL,
    PRIMARY KEY (market, symbol, bar_date)
);

-- Intervalo contiguo ya preguntado a los proveedores: lo que existe en él ya está guardado.
CREATE TABLE IF NOT EXISTS daily_price_coverage (
    market        VARCHAR(4)  NOT NULL,
    symbol        VARCHAR(30) NOT NULL,
    covered_from  DATE        NOT NULL,
    covered_to    DATE        NOT NULL,
    updated_at    TIMESTAMPTZ NOT NULL,
    version       BIGINT      NOT NULL,
    PRIMARY KEY (market, symbol)
);
